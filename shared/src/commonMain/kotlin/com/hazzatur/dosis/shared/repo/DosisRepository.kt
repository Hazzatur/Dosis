package com.hazzatur.dosis.shared.repo

import androidx.room3.withWriteTransaction
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.schedule.DoseExpander
import com.hazzatur.dosis.shared.schedule.DoseInfo
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.shared.sync.HybridClock
import com.hazzatur.dosis.shared.sync.MergeReport
import com.hazzatur.dosis.shared.sync.MergeRules
import com.hazzatur.dosis.shared.sync.PersonFields
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncMerger
import com.hazzatur.dosis.shared.sync.SyncRecord
import com.hazzatur.dosis.shared.sync.SyncTables
import com.hazzatur.dosis.shared.sync.personFields
import com.hazzatur.dosis.shared.sync.withPerson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Single entry point for all reads/writes. Local DB is the source of truth.
 *
 * Stamps: every USER write gets `updatedAt = hlc.stamp()`, `updatedBy = deviceId`, `dirty = true`.
 * Machine writes (generated PLANNED doses, reconciliation, snooze, alert bookkeeping) never touch
 * `updatedAt` / `updatedBy` / `dirty` (see [MergeRules] for why, and for how v0.1 rows are treated).
 * Business times (plannedAt, actualAt, stoppedAt, createdAt) are wall-clock.
 */
class DosisRepository(
    val db: AppDatabase,
    private val deviceId: String,
    private val clock: Clock = Clock.System,
    /** Invoked after any write that may change reminder timing. */
    private val onRemindersChanged: suspend () -> Unit = {},
    /** Invoked after a user-visible local change that should be synced (only queues work; never blocks). */
    private val onLocalChange: suspend () -> Unit = {},
    /**
     * v0.7: which people this device rings for ([RingScope], plan §5.1). Read once per ringing operation, outside write
     * transactions; any error counts as [RingScope.ALL] (fail-open). Settable so the app can wire it after the sync
     * controller exists.
     */
    var ringScope: suspend () -> RingScope = { RingScope.ALL },
) {
    private fun now() = clock.now().toEpochMilliseconds()

    /** Hybrid logical clock for user-write stamps (rule 9), seeded from the newest stamp in the database. */
    val hlc = HybridClock(wall = ::now, seed = ::maxStamp)

    data class AlertPolicy(val realertEveryMinutes: Int = 10, val maxAlerts: Int = 4)

    var alertPolicy = AlertPolicy()

    private suspend fun maxStamp(): Long = listOfNotNull(
        db.prescriptions().maxUpdatedAt(), db.medications().maxUpdatedAt(), db.doses().maxUpdatedAt(),
        db.vitals().maxUpdatedAt(), db.instructions().maxUpdatedAt(), db.appointments().maxUpdatedAt(),
        db.people().maxUpdatedAt(),
    ).maxOrNull() ?: 0L

    /** A fresh stamp. Always taken before opening a transaction (the first call reads the database). */
    private suspend fun stamp(): Long = hlc.stamp()

    // ---------- import ----------

    /**
     * Import a prescription for the default person (v0.6 behaviour). See [importPrescriptionInto].
     * @return the prescription id.
     */
    suspend fun importPrescription(file: PrescriptionFile): String = importPrescriptionInto(file, PersonEntity.DEFAULT_ID).prescriptionId

    /**
     * Import a prescription for [personId] (plan v0.7 §3). IDs are derived from the content, so importing the same
     * file twice for the same person writes nothing (user edits and answered questions are kept).
     *  - The default person keeps the v0.6 id scheme (devices that import the same file converge); any other person gets
     *    ids namespaced by its id (`stableId("rx", personId, …)`).
     *  - Both schemes are looked up first: found under [personId] → nothing written, [ImportResult.Outcome.ALREADY_SAME];
     *    found under another person (also after "Move to another person") → imported with namespaced ids, even for the
     *    default person, [ImportResult.Outcome.SAME_FILE_OTHER]. A second course for the same person is never created.
     * New rows carry [personId] with a fresh person stamp.
     */
    suspend fun importPrescriptionInto(file: PrescriptionFile, personId: String): ImportResult {
        val t = now()
        val s = stamp()
        val h = file.prescription
        val defaultRx = stableId("rx", h.title, h.issuedOn ?: "", h.prescriber)
        val personRx = stableId("rx", personId, h.title, h.issuedOn ?: "", h.prescriber)
        val person = PersonFields(personId, "", s, deviceId)
        val result = db.withWriteTransaction<ImportResult> {
            // Who already has this file, under either id scheme: the default (v0.6) ids and every person's namespaced ids
            // (a file another person imported first must be seen, or this would silently become a second course).
            val namespaced = (db.people().everything().map { it.id } + personId + PersonEntity.DEFAULT_ID).distinct()
                .map { stableId("rx", it, h.title, h.issuedOn ?: "", h.prescriber) }
            val ownersByRx = (listOf(defaultRx, personRx) + namespaced).distinct().associateWith { rx ->
                buildSet {
                    db.prescriptions().byId(rx)?.let { add(it.personId) }
                    for (m in file.medications) db.medications().byId(stableId("med", rx, m.name, m.strength))?.let { add(it.personId) }
                }
            }
            ownersByRx.entries.firstOrNull { personId in it.value }?.let {
                return@withWriteTransaction ImportResult(it.key, ImportResult.Outcome.ALREADY_SAME)
            }
            val others = ownersByRx.values.flatten().toSet()
            val prescriptionId = if (personId == PersonEntity.DEFAULT_ID && others.isEmpty()) defaultRx else personRx
            if (db.prescriptions().byId(prescriptionId) == null) {
                db.prescriptions().upsert(
                    PrescriptionEntity(
                        id = prescriptionId, title = h.title, prescriber = h.prescriber, issuedOn = h.issuedOn,
                        diagnosis = h.diagnosis, notes = h.notes, updatedAt = s, updatedBy = deviceId,
                    ).withPerson(person)
                )
            }
            for (m in file.medications) {
                val medId = stableId("med", prescriptionId, m.name, m.strength)
                if (db.medications().byId(medId) != null) continue
                val med = MedicationEntity(
                    id = medId, prescriptionId = prescriptionId, name = m.name,
                    strength = m.strength, form = m.form, doseAmount = m.doseAmount, doseUnit = m.doseUnit,
                    instructions = m.instructions, colorArgb = m.colorArgb,
                    scheduleJson = scheduleJson.encodeToString(ScheduleSpec.serializer(), m.schedule),
                    createdAt = t, updatedAt = s, updatedBy = deviceId,
                ).withPerson(person)
                db.medications().upsert(med)
                reconcile(med, t)
                // Doses already taken before importing are user facts: logged, stamped, synced.
                val taken = m.alreadyTaken.map { it.toEpochMilliseconds() }.toSet()
                db.doses().allForMedication(medId)
                    .filter { it.plannedAt in taken && it.status == DoseStatus.PLANNED && !it.deleted }
                    .forEach {
                        db.doses().upsert(DoseLogic.withSnapshot(it.copy(status = DoseStatus.TAKEN, actualAt = it.plannedAt, nextAlertAt = null,
                            updatedAt = s, updatedBy = deviceId, dirty = true), med))
                    }
            }
            for (i in file.instructions) {
                val id = stableId("ins", prescriptionId, i.kind.name, i.text)
                if (db.instructions().byId(id) != null) continue
                db.instructions().upsert(
                    InstructionEntity(
                        id = id, prescriptionId = prescriptionId, kind = i.kind, text = i.text,
                        startDate = i.startDate, endDate = i.endDate, updatedAt = s, updatedBy = deviceId,
                    ).withPerson(person)
                )
            }
            for (a in file.appointments) {
                val id = stableId("apt", prescriptionId, a.title, a.date)
                if (db.appointments().byId(id) != null) continue
                db.appointments().upsert(
                    AppointmentEntity(
                        id = id, prescriptionId = prescriptionId, title = a.title, date = a.date,
                        time = a.time, location = a.location, notes = a.notes, updatedAt = s, updatedBy = deviceId,
                    ).withPerson(person)
                )
            }
            ImportResult(
                prescriptionId,
                if (others.isEmpty()) ImportResult.Outcome.NEW else ImportResult.Outcome.SAME_FILE_OTHER,
                others,
            )
        }
        if (result.outcome != ImportResult.Outcome.ALREADY_SAME) {
            onRemindersChanged()
            onLocalChange()
        }
        return result
    }

    // ---------- medications ----------

    fun specOf(med: MedicationEntity): ScheduleSpec = scheduleJson.decodeFromString(ScheduleSpec.serializer(), med.scheduleJson)

    /**
     * Save a medication (new or edited; build it with `MedicationDraft.toEntity`). Planned doses are
     * reconciled with the saved schedule; history is never rewritten.
     * Person fields (v0.7): a new medication, or one whose person / group changed, gets a fresh person stamp; an edit
     * that keeps them keeps the existing person stamp.
     */
    suspend fun saveMedication(med: MedicationEntity) {
        val t = now()
        val s = stamp()
        db.withWriteTransaction {
            val existing = db.medications().byId(med.id)
            val saved = med.copy(
                updatedAt = s, updatedBy = deviceId, dirty = true,
                createdAt = existing?.createdAt ?: med.createdAt.takeIf { it > 0 } ?: t,
                // A deleted medication stays deleted (rule 3); the editor never offers this.
                deleted = med.deleted || existing?.deleted == true,
            ).let { it.withPerson(personStamp(it.personFields(), existing?.personFields(), s)) }
            db.medications().upsert(saved)
            reconcile(saved, t)
        }
        onRemindersChanged()
        onLocalChange()
    }

    /**
     * The person fields to store for a user write: unchanged person/group keeps [existing]'s stamp, anything else
     * (new row, moved, regrouped) gets the fresh stamp [s].
     */
    private fun personStamp(wanted: PersonFields, existing: PersonFields?, s: Long): PersonFields =
        if (existing != null && existing.personId == wanted.personId && existing.groupName == wanted.groupName) existing
        else wanted.copy(personAt = s, personBy = deviceId)

    /**
     * "Move to another person" (plan §2, MUST): sets the medication's person (and group; null keeps it when the person
     * is unchanged, else clears it) with a fresh person stamp. The row is re-stamped too so the move is pushed; its
     * doses (history included) follow, since a dose's person is its medication's. When every live medicine of its
     * prescription now belongs to that person, the prescription and its instructions / appointments move with it (so
     * the person's report and care plan are complete). Reminders are recalculated (the device may not ring for the new
     * person). @return false when the medication doesn't exist.
     */
    suspend fun movePerson(medicationId: String, personId: String, groupName: String? = null): Boolean {
        val s = stamp()
        val moved = db.withWriteTransaction {
            val med = db.medications().byId(medicationId) ?: return@withWriteTransaction false
            val group = (groupName ?: if (med.personId == personId) med.groupName else "").trim()
            if (med.personId == personId && med.groupName == group) return@withWriteTransaction true
            val p = PersonFields(personId, "", s, deviceId)
            db.medications().upsert(med.withPerson(p.copy(groupName = group)).copy(updatedAt = s, updatedBy = deviceId, dirty = true))
            val rxId = med.prescriptionId
            if (rxId != null && med.personId != personId &&
                db.medications().all().filter { it.prescriptionId == rxId }.all { it.personId == personId }
            ) {
                db.prescriptions().byId(rxId)?.takeIf { it.personId != personId }?.let {
                    db.prescriptions().upsert(it.withPerson(p).copy(updatedAt = s, updatedBy = deviceId, dirty = true))
                }
                db.instructions().everything().filter { it.prescriptionId == rxId && it.personId != personId }.forEach {
                    db.instructions().upsert(it.withPerson(p).copy(updatedAt = s, updatedBy = deviceId, dirty = true))
                }
                db.appointments().everything().filter { it.prescriptionId == rxId && it.personId != personId }.forEach {
                    db.appointments().upsert(it.withPerson(p).copy(updatedAt = s, updatedBy = deviceId, dirty = true))
                }
            }
            true
        }
        if (moved) {
            onRemindersChanged()
            onLocalChange()
        }
        return moved
    }

    /** Set a medication's group inside its person ("" = none); a person-field change with a fresh person stamp. */
    suspend fun setGroup(medicationId: String, groupName: String): Boolean {
        val med = db.medications().byId(medicationId) ?: return false
        return movePerson(medicationId, med.personId, groupName)
    }

    /** Distinct non-blank group names of [personId]'s live medications, sorted (the group list is derived, plan §2). */
    suspend fun groups(personId: String): List<String> =
        db.medications().all().filter { it.personId == personId && it.groupName.isNotBlank() }
            .map { it.groupName.trim() }.distinctBy { PersonRules.fold(it) }.sortedBy { PersonRules.fold(it) }

    /** Stop a course early (e.g. doctor says stop): planned doses after now are removed. */
    suspend fun stopMedication(medId: String) {
        val t = now()
        val s = stamp()
        db.withWriteTransaction {
            val med = db.medications().byId(medId) ?: return@withWriteTransaction
            val stopped = med.copy(stoppedAt = med.stoppedAt ?: t, updatedAt = s, updatedBy = deviceId, dirty = true)
            db.medications().upsert(stopped)
            reconcile(stopped, t)
        }
        onRemindersChanged()
        onLocalChange()
    }

    /**
     * Resume a stopped course (rule 8): clears `stoppedAt` and re-anchors the schedule at [nextDoseAt]
     * (remaining-count logic as for an edit). Doses between the stop and the resume are never generated.
     */
    suspend fun resumeMedication(medId: String, nextDoseAt: Long) {
        val t = now()
        val s = stamp()
        db.withWriteTransaction {
            val med = db.medications().byId(medId) ?: return@withWriteTransaction
            if (med.deleted) return@withWriteTransaction
            val spec = specOf(med)
            val history = db.doses().allForMedication(medId).map { it.info() }
            val at = Instant.fromEpochMilliseconds(nextDoseAt)
            val resumed = DoseExpander.reanchor(spec, spec, history, at, t)
            val row = med.copy(
                stoppedAt = null,
                scheduleJson = scheduleJson.encodeToString(ScheduleSpec.serializer(), resumed),
                updatedAt = s, updatedBy = deviceId, dirty = true,
            )
            db.medications().upsert(row)
            reconcile(row, t)
        }
        onRemindersChanged()
        onLocalChange()
    }

    /** Rule 4: tombstones the medication and its PLANNED doses; logged history (TAKEN/SKIPPED/UNKNOWN) is kept. */
    suspend fun deleteMedication(medId: String) {
        val t = now()
        val s = stamp()
        db.withWriteTransaction {
            val med = db.medications().byId(medId) ?: return@withWriteTransaction
            val deleted = med.copy(deleted = true, updatedAt = s, updatedBy = deviceId, dirty = true)
            db.medications().upsert(deleted)
            reconcile(deleted, t)
        }
        onRemindersChanged()
        onLocalChange()
    }

    /**
     * Rule 6: make the PLANNED rows of [med] match its schedule ([Reconciler]). Inserts generated rows,
     * tombstones / revives PLANNED rows; never touches stamps, dirty flags or logged doses.
     * Must run inside a write transaction.
     */
    private suspend fun reconcile(med: MedicationEntity, t: Long) {
        val spec = specOf(med)
        val plan = Reconciler.plan(med, spec, db.doses().allForMedication(med.id), t)
        if (plan.tombstone.isNotEmpty() || plan.revive.isNotEmpty()) db.doses().upsertAll(plan.tombstone + plan.revive)
        if (plan.insert.isNotEmpty()) db.doses().insertIgnore(plan.insert)
    }

    /** Reconcile one medication by id, in its own transaction, isolating failures (rule 6). */
    private suspend fun reconcileSafely(medId: String, t: Long): Boolean = try {
        db.withWriteTransaction {
            db.medications().byId(medId)?.let { reconcile(it, t) }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Never the name or the schedule: the id is enough to find it.
        log("reconcile failed for medication $medId: ${e::class.simpleName}")
        false
    }

    /**
     * Extend open-ended schedules and re-check every course; cheap and idempotent. Call on app start / daily.
     * One undecodable schedule never stops reminders for the other medications.
     */
    suspend fun extendHorizons() {
        val t = now()
        db.medications().all().forEach { reconcileSafely(it.id, t) }
        onRemindersChanged()
    }

    // ---------- doses ----------

    suspend fun take(doseId: String, atMs: Long = now()) = setStatus(doseId, DoseStatus.TAKEN, atMs)
    suspend fun skip(doseId: String) = setStatus(doseId, DoseStatus.SKIPPED, now())
    suspend fun markUnknown(doseId: String) = setStatus(doseId, DoseStatus.UNKNOWN, null)

    /** Log [doseId] as [status]; the amount snapshot follows [DoseLogic.withSnapshot]. Returns the previous row (for undo). */
    private suspend fun setStatus(doseId: String, status: DoseStatus, actualAt: Long?): DoseEntity? {
        val s = stamp()
        val d = db.withWriteTransaction<DoseEntity?> {
            val d = db.doses().byId(doseId) ?: return@withWriteTransaction null
            val med = db.medications().byId(d.medicationId)
            db.doses().upsert(DoseLogic.withSnapshot(
                d.copy(status = status, actualAt = actualAt, nextAlertAt = null, updatedAt = s, updatedBy = deviceId, dirty = true), med,
            ))
            d
        } ?: return null
        onRemindersChanged()
        onLocalChange()
        return d
    }

    /** Person key of a dose for the "one person per Take" rules: its medicine's person; null when the medicine is unknown. */
    private fun personKey(d: DoseEntity, meds: Map<String, MedicationEntity?>): String? = meds[d.medicationId]?.personId

    /** Log [rows] as TAKEN at [t] with stamp [s] (inside a transaction). */
    private suspend fun writeTaken(rows: List<DoseEntity>, meds: Map<String, MedicationEntity?>, t: Long, s: Long) {
        if (rows.isEmpty()) return
        db.doses().upsertAll(rows.map {
            DoseLogic.withSnapshot(
                it.copy(status = DoseStatus.TAKEN, actualAt = t, nextAlertAt = null, updatedAt = s, updatedBy = deviceId, dirty = true),
                meds[it.medicationId],
            )
        })
    }

    private suspend fun medsOf(doses: List<DoseEntity>): Map<String, MedicationEntity?> =
        doses.map { it.medicationId }.distinct().associateWith { db.medications().byId(it) }

    /**
     * Take every still-pending dose planned at [plannedAt]: the legacy entry (pre-v0.7 notifications, desktop/web
     * until they move to [takeShown]). v0.7: guarded, it writes only when the slot's pending doses are ONE person's,
     * else nothing (DECIDED 5: one tap never logs two people's doses). Returns previous rows for undo (empty when refused).
     */
    suspend fun takeAllInSlot(plannedAt: Long): List<DoseEntity> = takeAllInSlotOrNull(plannedAt) ?: emptyList()

    /** [takeAllInSlot] that tells a refusal apart: null = the slot's pending doses span 2+ people, nothing written. */
    suspend fun takeAllInSlotOrNull(plannedAt: Long): List<DoseEntity>? {
        val t = now()
        val s = stamp()
        val pending = db.withWriteTransaction<List<DoseEntity>?> {
            val pending = db.doses().pendingInSlot(plannedAt)
            val meds = medsOf(pending)
            if (pending.map { personKey(it, meds) }.toSet().size > 1) return@withWriteTransaction null
            writeTaken(pending, meds, t, s)
            pending
        }
        onRemindersChanged()
        if (!pending.isNullOrEmpty()) onLocalChange()
        return pending
    }

    /**
     * Take exactly the doses a notification / alarm section / Today card SHOWED (plan §5.1, RT C1/C4): one transaction
     * that logs `ids ∩ live PLANNED` and nothing else. No device scope inside, so it is deterministic.
     * @return the previous rows (for undo); `[]` when all were already logged (or don't exist); null — nothing written —
     *   when the ids span 2+ people (a dose whose medicine is unknown counts as its own person).
     */
    suspend fun takeShown(ids: Collection<String>): List<DoseEntity>? {
        val want = ids.distinct()
        if (want.isEmpty()) return emptyList()
        val t = now()
        val s = stamp()
        val taken = db.withWriteTransaction<List<DoseEntity>?> {
            val rows = db.doses().byIds(want).filter { !it.deleted }
            val meds = medsOf(rows)
            if (rows.map { personKey(it, meds) }.toSet().size > 1) return@withWriteTransaction null
            val pending = rows.filter { it.status == DoseStatus.PLANNED }.sortedBy { it.plannedAt }
            writeTaken(pending, meds, t, s)
            pending
        } ?: return null
        if (taken.isNotEmpty()) {
            onRemindersChanged()
            onLocalChange()
        }
        return taken
    }

    /**
     * The widget's Take button (v0.6): take the slot at [plannedAt] ONLY if the pending doses of the ids' person are
     * exactly [ids] (v0.7: one person; the slot may hold other people's doses, which are never touched). One write
     * transaction: the check and the write see the same rows, so a stale widget (a dose logged meanwhile here or on
     * another device, a re-planned slot, a second tap) writes nothing. Same stamping, snapshot, reminder and sync
     * behaviour as [takeAllInSlot].
     * @return the previous rows (as [takeAllInSlot]), or null when nothing was written.
     */
    suspend fun takeSlotIfExactly(plannedAt: Long, ids: List<String>): List<DoseEntity>? {
        val want = ids.sorted()
        if (want.isEmpty() || want.toSet().size != want.size) return null
        val t = now()
        val s = stamp()
        val pending = db.withWriteTransaction<List<DoseEntity>?> {
            val all = db.doses().pendingInSlot(plannedAt)
            val meds = medsOf(all)
            val wanted = all.filter { it.id in want.toSet() }
            if (wanted.size != want.size) return@withWriteTransaction null
            val persons = wanted.map { personKey(it, meds) }.toSet()
            if (persons.size != 1) return@withWriteTransaction null
            val person = persons.first()
            val pending = all.filter { personKey(it, meds) == person }
            if (pending.map { it.id }.sorted() != want) return@withWriteTransaction null
            writeTaken(pending, meds, t, s)
            pending
        } ?: return null
        onRemindersChanged()
        onLocalChange()
        return pending
    }

    /** This device's ring scope, never throwing (fail-open: any error = [RingScope.ALL]). Call outside transactions. */
    suspend fun currentRingScope(): RingScope = try {
        ringScope()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        log("ring scope unavailable: ${e::class.simpleName}")
        RingScope.ALL
    }

    /**
     * Snooze the slot's pending doses that ring here ([ringScope]); with [personId], only that person's (a per-person
     * notification or alarm section). Doses this device doesn't ring for keep their own bookkeeping.
     */
    suspend fun snoozeSlot(plannedAt: Long, minutes: Int, personId: String? = null) {
        val scope = currentRingScope()
        val t = now()
        val until = t + minutes * 60_000L
        val pending = db.doses().pendingInSlot(plannedAt)
        val meds = medsOf(pending)
        val mine = pending.filter { d ->
            val p = personKey(d, meds)
            scope.ringsFor(p) && (personId == null || p == personId)
        }
        // Device-local reminder bookkeeping: must NOT touch updatedAt/updatedBy/dirty, or a snooze
        // on one device would win last-write-wins against a "taken" from another device.
        db.doses().upsertAll(mine.map { it.copy(nextAlertAt = until) })
        onRemindersChanged()
    }

    /**
     * The slot's pending doses that ring on this device ([ringScope]), for notifications, the alarm page and their
     * clean-up (plan §5.1). Same rows as `db.doses().pendingInSlot` while the scope is [RingScope.ALL].
     */
    suspend fun alertPendingInSlot(plannedAt: Long): List<DoseEntity> {
        val scope = currentRingScope()
        val pending = db.doses().pendingInSlot(plannedAt)
        if (scope.isAll || pending.isEmpty()) return pending
        val meds = medsOf(pending)
        return pending.filter { scope.ringsFor(personKey(it, meds)) }
    }

    /**
     * Undo: restore rows as they were (re-arming reminders if still relevant). The undo is a user action
     * with a fresh stamp (rule 2), so it beats the TAKEN it reverts on every device. A row that was
     * tombstoned in the meantime (course stopped/deleted) stays tombstoned. A row restored as PLANNED loses its
     * amount snapshot (callers may pass copies of the logged row with `status = PLANNED`); a logged row keeps its own.
     */
    suspend fun restore(previous: List<DoseEntity>) {
        if (previous.isEmpty()) return
        val t = now()
        val s = stamp()
        db.withWriteTransaction {
            val current = db.doses().byIds(previous.map { it.id }).associateBy { it.id }
            db.doses().upsertAll(previous.map {
                val deleted = current[it.id]?.deleted ?: it.deleted
                val rearm = if (it.status == DoseStatus.PLANNED && it.nextAlertAt == null && it.plannedAt > t) it.plannedAt else it.nextAlertAt
                DoseLogic.withSnapshot(
                    it.copy(deleted = deleted, nextAlertAt = if (deleted) null else rearm, updatedAt = s, updatedBy = deviceId, dirty = true),
                    null,
                )
            })
        }
        onRemindersChanged()
        onLocalChange()
    }

    /**
     * Called when the reminder alarm fires. Returns the doses to notify about (those this device rings for), grouped by
     * planned slot, and schedules their re-alerts. Older doses that are superseded by a newer due dose of the same
     * medication stop ringing (they become "not logged"). See [collectDueAlertsScoped].
     */
    suspend fun collectDueAlerts(graceMs: Long = 30_000): Map<Long, List<DoseEntity>> = collectDueAlertsScoped(graceMs).inScope

    /**
     * [collectDueAlerts] split by this device's [ringScope] (read once, before the transaction; fail-open). Every due
     * dose gets the same bookkeeping (alert count, next re-alert) whether it rings here or not, so un-muting a person
     * never replays an old alert, and each re-alert re-evaluates the scope (a stale sync rings everyone).
     */
    suspend fun collectDueAlertsScoped(graceMs: Long = 30_000): DueAlerts {
        val t = now()
        val due = db.doses().dueAlerts(t + graceMs)
        if (due.isEmpty()) return DueAlerts.NONE
        val scope = currentRingScope()
        val inScope = mutableListOf<DoseEntity>()
        val outOfScope = mutableListOf<DoseEntity>()
        db.withWriteTransaction {
            val byMed = due.groupBy { it.medicationId }
            for ((medId, list) in byMed) {
                val med = db.medications().byId(medId)
                val rings = scope.ringsFor(med)
                val all = db.doses().forMedication(medId)
                val states = DoseLogic.classify(all, t + graceMs)
                for (d in list) {
                    if (states[d.id] == DoseState.NOT_LOGGED) {
                        db.doses().upsert(d.copy(nextAlertAt = null))
                        continue
                    }
                    val count = d.alertCount + 1
                    val next = if (count < alertPolicy.maxAlerts) t + alertPolicy.realertEveryMinutes * 60_000L else null
                    val updated = d.copy(alertCount = count, nextAlertAt = next)
                    db.doses().upsert(updated)
                    if (rings) inScope += updated else outOfScope += updated
                }
            }
        }
        // Ordered by slot time (a LinkedHashMap in key order; toSortedMap is JVM-only).
        fun bySlot(l: List<DoseEntity>) = l.groupBy { it.plannedAt }.entries.sortedBy { it.key }.associate { it.key to it.value }
        return DueAlerts(bySlot(inScope), bySlot(outOfScope))
    }

    suspend fun nextAlertAt(): Long? {
        db.doses().rearmFuture(now())
        return db.doses().nextAlertAt()
    }

    // ---------- vitals ----------

    /** Save a vital (person fields: fresh person stamp when new or moved, see [saveMedication]). */
    suspend fun saveVital(v: VitalEntity) {
        val s = stamp()
        val existing = db.vitals().byId(v.id)
        db.vitals().upsert(v.copy(updatedAt = s, updatedBy = deviceId, dirty = true).let { it.withPerson(personStamp(it.personFields(), existing?.personFields(), s)) })
        onLocalChange()
    }

    suspend fun deleteVital(id: String) {
        val s = stamp()
        val v = db.vitals().byId(id) ?: return
        db.vitals().upsert(v.copy(deleted = true, updatedAt = s, updatedBy = deviceId, dirty = true))
        onLocalChange()
    }

    fun newVital(takenAt: Long = now(), personId: String = PersonEntity.DEFAULT_ID) =
        VitalEntity(id = Uuid.random().toString(), takenAt = takenAt, updatedAt = now(), updatedBy = deviceId, personId = personId)

    // ---------- instructions & appointments ----------

    /** Save an instruction / question (person fields as in [saveVital]). */
    suspend fun saveInstruction(i: InstructionEntity) {
        val s = stamp()
        val existing = db.instructions().byId(i.id)
        db.instructions().upsert(i.copy(updatedAt = s, updatedBy = deviceId, dirty = true).let { it.withPerson(personStamp(it.personFields(), existing?.personFields(), s)) })
        onLocalChange()
    }

    /** Save an appointment (person fields as in [saveVital]). */
    suspend fun saveAppointment(a: AppointmentEntity) {
        val s = stamp()
        val existing = db.appointments().byId(a.id)
        db.appointments().upsert(a.copy(updatedAt = s, updatedBy = deviceId, dirty = true).let { it.withPerson(personStamp(it.personFields(), existing?.personFields(), s)) })
        onLocalChange()
    }

    suspend fun deleteInstruction(id: String) {
        val s = stamp()
        val i = db.instructions().byId(id) ?: return
        db.instructions().upsert(i.copy(deleted = true, updatedAt = s, updatedBy = deviceId, dirty = true))
        onLocalChange()
    }

    suspend fun deleteAppointment(id: String) {
        val s = stamp()
        val a = db.appointments().byId(id) ?: return
        db.appointments().upsert(a.copy(deleted = true, updatedAt = s, updatedBy = deviceId, dirty = true))
        onLocalChange()
    }

    // ---------- merge, backup, sync ----------

    /**
     * Merge records from a sync backend or a backup ([MergeRules], rule 6 for person fields), then reconcile the
     * touched medications. With [markDirty] the applied rows are queued for the next push (backup restore).
     * @param personForNew person of NEW rows whose record has no person keys (v1 restore); null = the default person
     *   with stamp 0 (sync).
     */
    suspend fun applyRemote(records: List<SyncRecord>, markDirty: Boolean = false, personForNew: String? = null): MergeReport {
        if (records.isEmpty()) return MergeReport()
        records.forEach { hlc.observe(it.updatedAt) }
        val restamp = stamp()
        val t = now()
        val merger = SyncMerger(db, deviceId) { runCatching { specOf(it) }.getOrNull() }
        val outcome = db.withWriteTransaction { merger.apply(records, markDirty, t, restamp, personForNew) }
        outcome.touchedMedications.forEach { reconcileSafely(it, t) }
        onRemindersChanged()
        return outcome.report
    }

    /**
     * What merging [backup] would do (plan v0.7 §3), without writing: the person mapping of a v2 backup (RT H3) and the
     * collision guard. v1: every row goes to [personForNew]; a backup row whose id exists here under another person is
     * a collision. v2: rows keep the backup's people (mapped); a row whose id exists here under a different person is a
     * collision (`restore_collision_mixed`: it was moved since).
     */
    suspend fun checkRestore(backup: Backup, personForNew: String = PersonEntity.DEFAULT_ID): RestoreCheck {
        Backup.requireSupported(backup)
        val v1 = backup.version < 2
        val remap = HashMap<String, String>()
        val newPeople = ArrayList<PersonEntity>()
        if (!v1) {
            for (p in backup.people) {
                val local = db.people().byId(p.id) ?: if (p.id == PersonEntity.DEFAULT_ID) PersonEntity.DEFAULT else null
                when {
                    local == null -> if (!p.deleted) newPeople += p
                    p.id == PersonEntity.DEFAULT_ID && p.name.isNotBlank() && local.name.isNotBlank() &&
                        PersonRules.fold(p.name) != PersonRules.fold(local.name) -> {
                        val id = newPersonId(p)
                        remap[p.id] = id
                        newPeople += p.copy(id = id)
                    }
                }
            }
        }
        fun target(personId: String) = if (v1) personForNew else remap[personId] ?: personId
        val owners = LinkedHashSet<String>()
        suspend fun check(id: String, personId: String, local: suspend (String) -> String?) {
            val mine = local(id) ?: return
            if (mine != target(personId)) owners += mine
        }
        backup.prescriptions.forEach { check(it.id, it.personId) { id -> db.prescriptions().byId(id)?.personId } }
        backup.medications.forEach { check(it.id, it.personId) { id -> db.medications().byId(id)?.personId } }
        backup.vitals.forEach { check(it.id, it.personId) { id -> db.vitals().byId(id)?.personId } }
        backup.instructions.forEach { check(it.id, it.personId) { id -> db.instructions().byId(id)?.personId } }
        backup.appointments.forEach { check(it.id, it.personId) { id -> db.appointments().byId(id)?.personId } }
        return RestoreCheck(backup.version, if (v1) personForNew else null, owners, newPeople, remap)
    }

    /** A new person id for a remapped backup person; deterministic per backup person so a second restore maps the same. */
    private fun newPersonId(p: PersonEntity) = "person-" + stableId("remap", p.id, p.name, p.createdAt.toString())

    /**
     * Merge a backup into local data (rule 11): merge only, never replace.
     *  - PLANNED doses in the backup are skipped (they are regenerated from the schedules here; a
     *    restore can add or update logged doses but never "un-log" one).
     *  - Original stamps are kept, so newer local data wins and an old backup can't resurrect stopped or
     *    deleted medications (rule 3).
     *  - v0.7 (plan §3): a v1 backup has no person fields: its records are stripped of the defaulted keys, existing rows
     *    keep their person and new rows go to [personForNew] (fresh person stamp). A v2 backup brings its people
     *    (mapped by [checkRestore]). The collision guard runs first: refused → [RestoreCollisionException], nothing
     *    written.
     * @throws IllegalArgumentException for a file that isn't a supported backup.
     */
    suspend fun restoreBackup(backup: Backup, personForNew: String = PersonEntity.DEFAULT_ID): MergeReport {
        val check = checkRestore(backup, personForNew)
        if (check.refused) throw RestoreCollisionException(check.collisionOwners)
        adoptLegacyPlannedDoses()
        val v1 = backup.version < 2
        val s = if (check.remap.isNotEmpty()) stamp() else 0L
        fun mapped(personId: String): PersonFields? = check.remap[personId]?.let { PersonFields(it, "", s, deviceId) }
        val records = buildList {
            if (!v1) backup.people.forEach { p -> add(SyncCodec.encode(check.remap[p.id]?.let { id -> check.newPeople.first { it.id == id } } ?: p)) }
            backup.prescriptions.forEach { e -> add(SyncCodec.encode(mapped(e.personId)?.let { e.withPerson(it) } ?: e)) }
            backup.medications.forEach { e -> add(SyncCodec.encode(mapped(e.personId)?.let { e.withPerson(it.copy(groupName = e.groupName)) } ?: e)) }
            backup.doses.filter { it.status != DoseStatus.PLANNED }.forEach { add(SyncCodec.encode(it)) }
            backup.vitals.forEach { e -> add(SyncCodec.encode(mapped(e.personId)?.let { e.withPerson(it) } ?: e)) }
            backup.instructions.forEach { e -> add(SyncCodec.encode(mapped(e.personId)?.let { e.withPerson(it) } ?: e)) }
            backup.appointments.forEach { e -> add(SyncCodec.encode(mapped(e.personId)?.let { e.withPerson(it) } ?: e)) }
        }.filter { it.updatedAt > 0 }.let { list -> if (v1) list.map(SyncCodec::stripPersonKeys) else list }
        val skippedPlanned = backup.doses.count { it.status == DoseStatus.PLANNED }
        val report = applyRemote(records, markDirty = true, personForNew = if (v1) personForNew else null)
        val t = now()
        db.medications().all().forEach { reconcileSafely(it.id, t) }
        onRemindersChanged()
        onLocalChange()
        return report.copy(skipped = report.skipped + skippedPlanned)
    }

    /**
     * v0.1 compatibility (see [MergeRules]): while this database has never exchanged data with another
     * copy, every dirty real-stamped PLANNED dose is adopted as a generated row (0, "", clean).
     * Only stamps change; ids, statuses, plannedAt and reminders stay exactly as they are.
     * Called before the first sync and before a restore. @return rows adopted.
     */
    suspend fun adoptLegacyPlannedDoses(): Int {
        if (hasExchangedData()) return 0
        return db.withWriteTransaction { db.doses().adoptLegacyPlanned() }
    }

    /** True once any row was pushed/pulled (clean with a real stamp) or written by another device. */
    suspend fun hasExchangedData(): Boolean =
        db.prescriptions().anySynced(deviceId) + db.medications().anySynced(deviceId) + db.doses().anySynced(deviceId) +
            db.vitals().anySynced(deviceId) + db.instructions().anySynced(deviceId) + db.appointments().anySynced(deviceId) +
            db.people().anySynced(deviceId) > 0

    suspend fun dirtyRecords(limit: Int): List<SyncRecord> = dirtyRecords(limit, emptySet())

    /**
     * Up to [limit] dirty records, parents first (people, prescriptions, medications, then the rest).
     * Generated PLANNED doses (updatedAt = 0) are never included (rule 2).
     * @param exclude "table/id" keys to leave out (rejected earlier in the same session)
     */
    suspend fun dirtyRecords(limit: Int, exclude: Set<String>): List<SyncRecord> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<SyncRecord>()
        val n = limit + exclude.size
        suspend fun take(rows: suspend (Int) -> List<SyncRecord>) {
            if (out.size >= limit) return
            out += rows(n).filter { syncKey(it) !in exclude }.take(limit - out.size)
        }
        take { k -> db.people().dirty(k).map(SyncCodec::encode) }
        take { k -> db.prescriptions().dirty(k).map(SyncCodec::encode) }
        take { k -> db.medications().dirty(k).map(SyncCodec::encode) }
        take { k -> db.doses().dirty(k).filter { !MergeRules.isGenerated(it) }.map(SyncCodec::encode) }
        take { k -> db.vitals().dirty(k).map(SyncCodec::encode) }
        take { k -> db.instructions().dirty(k).map(SyncCodec::encode) }
        take { k -> db.appointments().dirty(k).map(SyncCodec::encode) }
        return out
    }

    /** Clear dirty only where the row still has the pushed (updatedAt, updatedBy) (rule 10). */
    suspend fun markPushed(records: List<SyncRecord>) {
        if (records.isEmpty()) return
        db.withWriteTransaction {
            for (r in records) {
                when (r.table) {
                    SyncTables.PRESCRIPTION -> db.prescriptions().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.MEDICATION -> db.medications().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.DOSE -> db.doses().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.VITAL -> db.vitals().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.INSTRUCTION -> db.instructions().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.APPOINTMENT -> db.appointments().markPushed(r.id, r.updatedAt, r.updatedBy)
                    SyncTables.PERSON -> db.people().markPushed(r.id, r.updatedAt, r.updatedBy)
                }
            }
        }
    }

    /** Queue every user-stamped row for push again (new backend, or the server's epoch changed). */
    suspend fun markAllDirty() {
        db.withWriteTransaction {
            db.prescriptions().markAllDirty(); db.medications().markAllDirty(); db.doses().markAllDirty()
            db.vitals().markAllDirty(); db.instructions().markAllDirty(); db.appointments().markAllDirty()
            db.people().markAllDirty()
        }
    }

    /**
     * Re-stamp rows a backend rejected as `future_timestamp` (rule 9) at [newAt], only if they still
     * carry the rejected stamp. They stay dirty. @return the re-stamped records.
     */
    suspend fun restamp(records: List<SyncRecord>, newAt: Long): List<SyncRecord> {
        if (records.isEmpty()) return emptyList()
        val done = ArrayList<SyncRecord>()
        db.withWriteTransaction {
            for (r in records) {
                val n = when (r.table) {
                    SyncTables.PRESCRIPTION -> db.prescriptions().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.MEDICATION -> db.medications().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.DOSE -> db.doses().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.VITAL -> db.vitals().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.INSTRUCTION -> db.instructions().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.APPOINTMENT -> db.appointments().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    SyncTables.PERSON -> db.people().restamp(r.id, r.updatedAt, r.updatedBy, newAt)
                    else -> 0
                }
                if (n > 0) done += r.copy(updatedAt = newAt)
            }
        }
        return done
    }

    // ---------- as needed (PRN), rule 12 ----------

    /**
     * Guard for an as-needed dose at [atMs]. A block is advice: the app records, it doesn't dispense.
     *  - MIN_INTERVAL: another TAKEN dose of this medication (scheduled or as-needed) closer than the minimum spacing;
     *  - MAX_PER_DAY: TAKEN doses of this medication in the rolling 24 h before [atMs] already at the maximum.
     * Taken time = actualAt, else plannedAt. When both apply, the one that lasts longer is reported.
     */
    suspend fun asNeededCheck(medId: String, atMs: Long = nowMs()): PrnCheck {
        val med = db.medications().byId(medId)
        val rule = med?.let { runCatching { specOf(it) }.getOrNull()?.rule } as? ScheduleRule.AsNeeded
        val minInterval = rule?.minIntervalMinutes?.takeIf { it > 0 }
        val maxPerDay = rule?.maxPerDay?.takeIf { it > 0 }
        val day = 24.hours.inWholeMilliseconds

        val taken = db.doses().takenForMedication(medId).map { it.takenAt() }
        val lastTaken = taken.filter { it <= atMs }.maxOrNull()
        val inDay = taken.filter { it > atMs - day && it <= atMs }.sorted()

        var block: PrnBlock? = null
        var nextAllowed: Long? = null
        if (minInterval != null) {
            val spacing = minInterval * 60_000L
            val near = taken.filter { kotlin.math.abs(it - atMs) < spacing }.maxOrNull()
            if (near != null) { block = PrnBlock.MIN_INTERVAL; nextAllowed = near + spacing }
        }
        if (maxPerDay != null && inDay.size >= maxPerDay) {
            // The count drops below the maximum when this dose leaves the 24 h window.
            val freesAt = inDay[inDay.size - maxPerDay] + day
            if (nextAllowed == null || freesAt > nextAllowed) { block = PrnBlock.MAX_PER_DAY; nextAllowed = freesAt }
        }

        // v0.7: only this medicine's person's doses (AP 0.6): a child's stacking warning never lists an adult's medicines.
        val recentAll = recentTaken(med?.personId ?: PersonEntity.DEFAULT_ID, atMs)

        return PrnCheck(
            allowed = block == null, block = block, lastTakenAt = lastTaken, nextAllowedAt = nextAllowed,
            takenLast24h = inDay.size, maxPerDay = maxPerDay, recentAll = recentAll, minIntervalMinutes = minInterval,
        )
    }

    /**
     * Doses of [personId]'s medicines actually taken in the 24 h up to [atMs], newest first (the PRN guard's "recent"
     * list, per person: plan §5.1, UX 1.9). A dose of an unknown medicine is never listed.
     */
    suspend fun recentTaken(personId: String, atMs: Long = nowMs()): List<RecentDose> {
        val recent = db.doses().takenBetween(atMs - 24.hours.inWholeMilliseconds, atMs)
        val meds = recent.map { it.medicationId }.distinct().associateWith { db.medications().byId(it) }
        return recent.mapNotNull {
            val m = meds[it.medicationId]?.takeIf { m -> m.personId == personId } ?: return@mapNotNull null
            RecentDose(it.medicationId, m.name, m.strength, it.takenAt())
        }.sortedByDescending { it.takenAt }
    }

    /** Log an as-needed dose (always records; the UI decides about overrides). Null if the medication is gone. */
    suspend fun takeAsNeeded(medId: String, atMs: Long = nowMs(), note: String = ""): DoseEntity? {
        val s = stamp()
        val row = db.withWriteTransaction {
            val med = db.medications().byId(medId)
            if (med == null || med.deleted) return@withWriteTransaction null
            // (medicationId, plannedAt) is unique: move by 1 ms until free, never overwrite another entry.
            var p = atMs
            while (db.doses().inSlot(medId, p).isNotEmpty()) p++
            val d = DoseEntity(
                id = DoseLogic.asNeededId(medId, Uuid.random().toString()), medicationId = medId, plannedAt = p,
                status = DoseStatus.TAKEN, actualAt = atMs, nextAlertAt = null, note = note,
                updatedAt = s, updatedBy = deviceId, dirty = true,
                amount = med.doseAmount, amountUnit = med.doseUnit,
            )
            db.doses().insert(d)
            d
        }
        if (row != null) onLocalChange()
        return row
    }

    suspend fun undoAsNeeded(doseId: String) {
        val s = stamp()
        val d = db.doses().byId(doseId) ?: return
        if (!DoseLogic.isAsNeeded(d) || d.deleted) return
        db.doses().upsert(d.copy(deleted = true, nextAlertAt = null, updatedAt = s, updatedBy = deviceId, dirty = true))
        onLocalChange()
    }

    // ---------- people (v0.7, plan §2) ----------

    /** Live people in display order; the default person is always included (synthesized blank if its row is missing). */
    suspend fun people(): List<PersonEntity> = withDefault(db.people().all())

    /** [people] as a flow. */
    fun observePeople(): Flow<List<PersonEntity>> = db.people().observeAll().map(::withDefault)

    /** Every person including tombstones (they keep their name/label for rows that still point at them), default included. */
    suspend fun everyone(): List<PersonEntity> = withDefault(db.people().everything())

    /**
     * [everyone] for reminder surfaces (notifications, alarm page, desktop/web alerts): without the blank default person
     * once someone else exists and it owns no medicine. After a re-key on connect the default stays as an empty row, and
     * counting it would turn a one-person household's "Take all" into "Take all · Uno" (plan §6: one person = v0.6 words).
     */
    suspend fun everyoneShown(): List<PersonEntity> {
        val all = everyone()
        val def = all.firstOrNull { it.id == PersonEntity.DEFAULT_ID } ?: return all
        if (def.name.isNotBlank() || def.label.isNotBlank()) return all
        if (all.none { it.id != def.id && !it.deleted }) return all
        if (db.medications().all().any { it.personId == def.id }) return all
        return all - def
    }

    /** [everyone] as a flow, for labels. */
    fun observeEveryone(): Flow<List<PersonEntity>> = db.people().observeEverything().map(::withDefault)

    /** One person (tombstones included); the default person is synthesized if its row is missing. Null = unknown here. */
    suspend fun person(id: String): PersonEntity? =
        db.people().byId(id) ?: if (id == PersonEntity.DEFAULT_ID) PersonEntity.DEFAULT else null

    private fun withDefault(list: List<PersonEntity>): List<PersonEntity> {
        val all = if (list.any { it.id == PersonEntity.DEFAULT_ID }) list.map { if (it.id == PersonEntity.DEFAULT_ID) it.copy(deleted = false) else it }
        else listOf(PersonEntity.DEFAULT) + list
        return PersonLabel.ordered(all)
    }

    /**
     * The People screen's list: [people], minus the default person when it owns no live rows, has a blank name and
     * another person exists (plan §2).
     */
    suspend fun visiblePeople(): List<PersonEntity> {
        val all = people()
        if (all.size < 2) return all
        val def = all.first { it.id == PersonEntity.DEFAULT_ID }
        return if (def.name.isBlank() && personUsage(PersonEntity.DEFAULT_ID).isEmpty) all - def else all
    }

    /** Ids of the live people (for [RingScope.livePeople]). */
    suspend fun livePersonIds(): Set<String> = people().mapTo(LinkedHashSet()) { it.id }

    /** Insert the blank default row if it's missing (nothing depends on it: reads synthesize it). */
    suspend fun ensureDefaultPerson() {
        db.people().insertIgnore(PersonEntity.DEFAULT)
    }

    /** Live rows pointing at [personId] (stopped medicines included; deleted rows not). */
    suspend fun personUsage(personId: String): PersonUsage = PersonUsage(
        medications = db.medications().all().count { it.personId == personId },
        prescriptions = db.prescriptions().everything().count { !it.deleted && it.personId == personId },
        vitals = db.vitals().everything().count { !it.deleted && it.personId == personId },
        instructions = db.instructions().everything().count { !it.deleted && it.personId == personId },
        appointments = db.appointments().everything().count { !it.deleted && it.personId == personId },
    )

    /**
     * Add a person (id `person-<uuid>`), placed after everyone else. The caller validates with [PersonRules] (and, with
     * sync, the old-server and "update every device" checks of plan §6). @return the saved row.
     */
    suspend fun addPerson(name: String, label: String, colorArgb: Long? = null): PersonEntity {
        val s = stamp()
        val order = (db.people().everything().maxOfOrNull { it.sortOrder } ?: 0) + 1
        val p = PersonEntity(
            id = "person-${Uuid.random()}", name = name.trim(), label = label.trim(), colorArgb = colorArgb,
            sortOrder = order, createdAt = now(), updatedAt = s, updatedBy = deviceId, dirty = true,
        )
        db.people().upsert(p)
        onLocalChange()
        return p
    }

    /** Rename / relabel / recolour (also the default person: naming it). Plain LWW with a fresh stamp. */
    suspend fun savePerson(person: PersonEntity) {
        val s = stamp()
        val existing = person(person.id)
        db.people().upsert(
            person.copy(
                name = person.name.trim(), label = person.label.trim(),
                createdAt = existing?.createdAt ?: person.createdAt.takeIf { it > 0 } ?: now(),
                deleted = if (person.id == PersonEntity.DEFAULT_ID) false else person.deleted,
                updatedAt = s, updatedBy = deviceId, dirty = true,
            )
        )
        onRemindersChanged()
        onLocalChange()
    }

    /**
     * Delete = a tombstone that keeps name and label (rows orphaned by a concurrent "add for X" still show who it was,
     * and ring). Refused for the default person and while any live row references it.
     */
    suspend fun deletePerson(id: String): DeletePersonResult {
        if (id == PersonEntity.DEFAULT_ID) return DeletePersonResult.DefaultPerson
        val p = db.people().byId(id) ?: return DeletePersonResult.NotFound
        val usage = personUsage(id)
        if (!usage.isEmpty) return DeletePersonResult.InUse(usage)
        if (p.deleted) return DeletePersonResult.Deleted
        val s = stamp()
        db.people().upsert(p.copy(deleted = true, updatedAt = s, updatedBy = deviceId, dirty = true))
        onRemindersChanged()
        onLocalChange()
        return DeletePersonResult.Deleted
    }

    /** "Restore" a deleted person: a fresh-stamp undelete. @return false when unknown. */
    suspend fun restorePerson(id: String): Boolean {
        val p = db.people().byId(id) ?: return false
        if (!p.deleted) return true
        db.people().upsert(p.copy(deleted = false, updatedAt = stamp(), updatedBy = deviceId, dirty = true))
        onRemindersChanged()
        onLocalChange()
        return true
    }

    /**
     * First connect of a database that never exchanged data and whose default person owns live rows (plan §4.7, RT H3):
     * before the first push, the local default person becomes a new person `person-<uuid>` named [name]/[label]; every
     * row of the 5 person tables that pointed at the default gets the new id with a fresh person stamp (and is queued
     * for push); the default row goes back to blank with stamp 0. O(rows of those tables), UI path only.
     * @return the new person's id.
     */
    suspend fun rekeyDefaultPerson(name: String, label: String, colorArgb: Long? = null): String {
        val s = stamp()
        val id = "person-${Uuid.random()}"
        val p = PersonFields(id, "", s, deviceId)
        db.withWriteTransaction {
            val old = db.people().byId(PersonEntity.DEFAULT_ID)
            db.people().upsert(
                PersonEntity(
                    id = id, name = name.trim(), label = label.trim(), colorArgb = colorArgb ?: old?.colorArgb,
                    sortOrder = old?.sortOrder ?: 0, createdAt = now(), updatedAt = s, updatedBy = deviceId, dirty = true,
                )
            )
            db.people().upsert(PersonEntity.DEFAULT)
            val def = PersonEntity.DEFAULT_ID
            db.prescriptions().everything().filter { it.personId == def }.forEach { db.prescriptions().upsert(it.withPerson(p).copy(dirty = it.dirty || it.updatedAt > 0)) }
            db.medications().everything().filter { it.personId == def }.forEach { db.medications().upsert(it.withPerson(p.copy(groupName = it.groupName)).copy(dirty = it.dirty || it.updatedAt > 0)) }
            db.vitals().everything().filter { it.personId == def }.forEach { db.vitals().upsert(it.withPerson(p).copy(dirty = it.dirty || it.updatedAt > 0)) }
            db.instructions().everything().filter { it.personId == def }.forEach { db.instructions().upsert(it.withPerson(p).copy(dirty = it.dirty || it.updatedAt > 0)) }
            db.appointments().everything().filter { it.personId == def }.forEach { db.appointments().upsert(it.withPerson(p).copy(dirty = it.dirty || it.updatedAt > 0)) }
        }
        onRemindersChanged()
        onLocalChange()
        return id
    }

    fun newId(): String = Uuid.random().toString()
    fun nowMs(): Long = now()
    val device: String get() = deviceId

    companion object {
        /** Deterministic id from content (FNV-1a, 2×64 bit), so the same import on two devices yields the same ids. */
        fun stableId(vararg parts: String): String {
            val text = parts.joinToString("\u0000")
            fun fnv(seed: ULong): ULong {
                var x = seed
                for (c in text) { x = x xor c.code.toULong(); x *= 0x100000001b3UL }
                return x
            }
            val a = fnv(0xcbf29ce484222325UL).toString(16).padStart(16, '0')
            val b = fnv(0x84222325cbf29ce4UL).toString(16).padStart(16, '0')
            return "${a.substring(0, 8)}-${a.substring(8, 12)}-${a.substring(12, 16)}-${b.substring(0, 4)}-${b.substring(4, 16)}"
        }

        val scheduleJson = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }

        /** Diagnostics sink. Messages carry ids only, never names, notes or tokens. */
        var log: (String) -> Unit = { println("Dosis: $it") }

        fun syncKey(r: SyncRecord) = "${r.table}/${r.id}"
    }
}

internal fun DoseEntity.takenAt(): Long = actualAt ?: plannedAt

internal fun DoseEntity.info() = DoseInfo(
    plannedAt = plannedAt, logged = status != DoseStatus.PLANNED, deleted = deleted, asNeeded = DoseLogic.isAsNeeded(this),
)
