package com.hazzatur.dosis.shared.importer

import androidx.room3.executeSQL
import androidx.room3.withWriteTransaction
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.Reconciler
import com.hazzatur.dosis.shared.schedule.DoseExpander
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.shared.sync.PersonFields
import com.hazzatur.dosis.shared.sync.withPerson
import kotlin.time.Instant

/**
 * Replace all user data with a backup: "Undo last restore" (back to the safety copy written just before a restore)
 * and "Replace all data…" in the restore preview (bring back a medicine deleted by mistake, clean up after merging
 * the wrong file). A merge can't do either (a merge never removes rows and newer stamps win), so this replaces.
 *
 * Callers must: only run it while sync is not connected and no alarm is ringing; write a fresh safety backup of
 * the current state first and abort if that fails (so the replace itself can be undone); recalculate reminders
 * afterwards. The undo is only offered if [touchedServer] is false (see there for why); a user replace on data that
 * was synced before is allowed with a warning that reconnecting merges the server's data back. Before a user
 * replace, [remindersStopped] lists by name the medicines that would stop ringing.
 *
 * What happens, in one write transaction:
 *  - every row of every user table is removed, then every row of the backup is inserted with its own
 *    id, values, `updatedAt` and `updatedBy` (tombstones included);
 *  - user-stamped rows (`updatedAt > 0`) are marked dirty, so if sync is turned on later they are offered to the
 *    server again (the server keeps whichever version is newer, as for any merge). Generated PLANNED doses
 *    (`updatedAt = 0`) stay clean: they are never pushed;
 *  - reminder bookkeeping is device-local and is not taken from the file: a PLANNED dose that is still PLANNED here
 *    keeps this phone's current `nextAlertAt`/`alertCount` (an alert that was already pending stays pending, nothing
 *    new starts); any other PLANNED dose rings only if it is in the future. A past dose never starts ringing because
 *    of an undo: it shows up as "not logged" for back-filling instead. A PLANNED dose of a medicine that is deleted
 *    or missing in the file is stored deleted (never rings).
 * Afterwards every course is reconciled ([DosisRepository.extendHorizons]), which also recalculates the alarm.
 *
 * People (v0.7, plan §3): a v2 backup replaces the people too. A v1 backup has none: the people here are kept (no
 * named person is wiped), the chosen person is created if needed, and every row of the file is put on it; the
 * confirm lists [peopleLosingData] (`replace_removes_person`) and [remindersStopped] with the person's label.
 */
object ReplaceRestore {

    /**
     * True if any row here or in [backup] was exchanged with a sync server (clean with a real stamp). Then a
     * replace could be silently reverted by the server on the next sync (rows it removes come back, older values
     * lose against newer ones), so the undo is not offered. Rows that merely came from another phone's backup
     * don't count (a merge restore marks them dirty).
     */
    suspend fun touchedServer(db: AppDatabase, backup: Backup): Boolean =
        everSynced(backup) || everSynced(Backup.from(db, 0))

    /**
     * Medicines ("name strength", sorted) that ring on this phone now (a scheduled dose after [nowMs]) but would
     * not after replacing with [incoming]: absent, deleted or stopped there, or their schedule there has ended.
     * Not listed: a medicine the backup has under another id with the same name and strength that still rings.
     * Never throws: a schedule that can't be read counts as ringing here and as silent in the backup, so the
     * medicine is listed rather than hidden.
     */
    fun remindersStopped(
        current: Backup, incoming: Backup, nowMs: Long,
        /** v0.7: the person's label for a person id; lines become "Uno: Testamol 75 mg" (RT M3). Null = v0.6 lines. */
        personLabel: ((String) -> String)? = null,
        /** v0.7: for a v1 [incoming], the person its rows will belong to. */
        personForV1: String = PersonEntity.DEFAULT_ID,
    ): List<String> {
        fun personOf(m: MedicationEntity, file: Boolean) = if (file && incoming.version < 2) personForV1 else m.personId
        val ringingAfter = incoming.medications.filter { ringsAfter(it, nowMs) ?: false }
        val idsAfter = ringingAfter.mapTo(HashSet()) { it.id }
        val labelsAfter = ringingAfter.mapTo(HashSet()) { personOf(it, true) to label(it) }
        return current.medications
            .filter { ringsAfter(it, nowMs) ?: true }
            .filter { it.id !in idsAfter && (it.personId to label(it)) !in labelsAfter }
            .map { m -> if (personLabel != null) "${personLabel(m.personId)}: ${label(m)}" else label(m) }
            .distinct().sorted()
    }

    /**
     * People who have live data here and would have none after replacing with [incoming] (`replace_removes_person`).
     * v1 [incoming]: every person except [personForV1] that has data; v2: people without live rows in the file.
     */
    fun peopleLosingData(current: Backup, incoming: Backup, personForV1: String = PersonEntity.DEFAULT_ID): List<String> {
        fun owners(b: Backup, v1Target: String?): Set<String> {
            val out = LinkedHashSet<String>()
            fun own(p: String) { out += v1Target ?: p }
            b.medications.filter { !it.deleted }.forEach { own(it.personId) }
            b.prescriptions.filter { !it.deleted }.forEach { own(it.personId) }
            b.vitals.filter { !it.deleted }.forEach { own(it.personId) }
            b.instructions.filter { !it.deleted }.forEach { own(it.personId) }
            b.appointments.filter { !it.deleted }.forEach { own(it.personId) }
            return out
        }
        val after = owners(incoming, if (incoming.version < 2) personForV1 else null)
        return owners(current, null).filter { it !in after }
    }

    /** Whether [med]'s schedule has a dose after [nowMs]; null if the schedule can't be read. */
    private fun ringsAfter(med: MedicationEntity, nowMs: Long): Boolean? {
        if (med.deleted) return false
        return runCatching {
            val spec = DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), med.scheduleJson)
            val horizon = Instant.fromEpochMilliseconds(nowMs + DoseExpander.OPEN_ENDED_HORIZON.inWholeMilliseconds)
            DoseExpander.plannedFor(spec, med.createdAt, med.stoppedAt, med.deleted, horizon).any { it > nowMs }
        }.getOrNull()
    }

    private fun label(m: MedicationEntity) = if (m.strength.isBlank()) m.name else "${m.name} ${m.strength}"

    private fun everSynced(b: Backup): Boolean =
        b.prescriptions.any { !it.dirty && it.updatedAt > 0 } ||
            b.medications.any { !it.dirty && it.updatedAt > 0 } ||
            b.doses.any { !it.dirty && it.updatedAt > 0 } ||
            b.vitals.any { !it.dirty && it.updatedAt > 0 } ||
            b.instructions.any { !it.dirty && it.updatedAt > 0 } ||
            b.appointments.any { !it.dirty && it.updatedAt > 0 } ||
            b.people.any { !it.dirty && it.updatedAt > 0 }

    /**
     * Replace all user data with [backup] (see the class comment). [personForV1]: the person every row of a v1 file
     * goes to (ignored for v2). @throws IllegalArgumentException if unsupported.
     */
    suspend fun replace(repo: DosisRepository, backup: Backup, personForV1: String = PersonEntity.DEFAULT_ID) {
        Backup.requireSupported(backup)
        val v1 = backup.version < 2
        val b = if (v1) onPerson(backup, personForV1, if (personForV1 == PersonEntity.DEFAULT_ID) 0L else repo.hlc.stamp(), repo.device) else backup
        replaceWith(repo, b, keepPeople = v1)
        if (v1 && personForV1 == PersonEntity.DEFAULT_ID) repo.ensureDefaultPerson()
        // Regenerate the planning window for today's time and recalculate the alarm (onRemindersChanged).
        repo.extendHorizons()
    }

    /** Every row of a v1 [backup] on [personId] (stamp [at] by [by]; 0 = a never-assigned default like after the migration). */
    private fun onPerson(backup: Backup, personId: String, at: Long, by: String): Backup {
        val p = if (at == 0L) PersonFields.ABSENT.copy(personId = personId) else PersonFields(personId, "", at, by)
        return backup.copy(
            prescriptions = backup.prescriptions.map { it.withPerson(p) },
            medications = backup.medications.map { it.withPerson(p) },
            vitals = backup.vitals.map { it.withPerson(p) },
            instructions = backup.instructions.map { it.withPerson(p) },
            appointments = backup.appointments.map { it.withPerson(p) },
        )
    }

    private suspend fun replaceWith(repo: DosisRepository, backup: Backup, keepPeople: Boolean) {
        val db = repo.db
        // Keep the stamp clock ahead of everything in the file (it already is: the file is older than this database).
        maxStamp(backup)?.let { repo.hlc.observe(it) }
        val t = repo.nowMs()
        db.withWriteTransaction {
            val alerts = db.doses().everything()
                .filter { it.status == DoseStatus.PLANNED && !it.deleted }
                .associate { it.id to (it.nextAlertAt to it.alertCount) }

            for (table in TABLES) if (!(keepPeople && table == "person")) executeSQL("DELETE FROM `$table`")

            if (!keepPeople && backup.people.isNotEmpty()) {
                db.people().upsert(*backup.people.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }

            if (backup.prescriptions.isNotEmpty()) {
                db.prescriptions().upsert(*backup.prescriptions.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }
            if (backup.medications.isNotEmpty()) {
                db.medications().upsert(*backup.medications.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }
            // Only medicines that exist and aren't deleted in the file may ring (the reconcile below skips deleted
            // ones). A file the app wrote is always consistent; this guards a hand-edited or damaged one.
            val live = backup.medications.filter { !it.deleted }.mapTo(HashSet()) { it.id }
            if (backup.doses.isNotEmpty()) db.doses().upsertAll(backup.doses.map { dose(it, alerts, t, it.medicationId in live) })
            if (backup.vitals.isNotEmpty()) {
                db.vitals().upsert(*backup.vitals.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }
            if (backup.instructions.isNotEmpty()) {
                db.instructions().upsert(*backup.instructions.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }
            if (backup.appointments.isNotEmpty()) {
                db.appointments().upsert(*backup.appointments.map { it.copy(dirty = it.dirty || it.updatedAt > 0) }.toTypedArray())
            }
        }
    }

    private fun dose(d: DoseEntity, alerts: Map<String, Pair<Long?, Int>>, nowMs: Long, medLive: Boolean): DoseEntity {
        val dirty = if (d.updatedAt > 0) true else d.dirty
        if (d.status != DoseStatus.PLANNED || d.deleted) return d.copy(nextAlertAt = null, dirty = dirty)
        // A planned dose of a deleted or missing medicine is removed, like deleteMedication does.
        if (!medLive) return d.copy(deleted = true, nextAlertAt = null, dirty = dirty)
        val here = alerts[d.id]
        return if (here != null) {
            d.copy(nextAlertAt = here.first, alertCount = here.second, dirty = dirty)
        } else {
            d.copy(nextAlertAt = Reconciler.alertFor(d.plannedAt, nowMs), alertCount = 0, dirty = dirty)
        }
    }

    private fun maxStamp(b: Backup): Long? = listOfNotNull(
        b.prescriptions.maxOfOrNull { it.updatedAt }, b.medications.maxOfOrNull { it.updatedAt },
        b.doses.maxOfOrNull { it.updatedAt }, b.vitals.maxOfOrNull { it.updatedAt },
        b.instructions.maxOfOrNull { it.updatedAt }, b.appointments.maxOfOrNull { it.updatedAt },
        b.people.maxOfOrNull { it.updatedAt },
    ).maxOrNull()

    /** Every user table (children first; `person` is the parent of everything, so last). */
    private val TABLES = listOf("dose", "vital", "instruction", "appointment", "medication", "prescription", "person")
}
