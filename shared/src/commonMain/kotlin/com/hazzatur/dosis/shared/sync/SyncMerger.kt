package com.hazzatur.dosis.shared.sync

import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.schedule.ScheduleSpec

/**
 * Applies remote / backup records to the local database with [MergeRules].
 * Must run inside a write transaction; the caller then reconciles [Outcome.touchedMedications].
 *
 * ## Rule 6: person fields (v0.7)
 * Prescriptions, medications, vitals, instructions and appointments carry [PersonFields]. They merge on their own stamp
 * (personAt, personBy), independently of the row:
 *  - the incoming fields are the record's keys, or [PersonFields.ABSENT] when it has none (a v0.6 writer); a record
 *    without keys for a row we don't have gets `personForNew` with a fresh person stamp (v1 restore), else ABSENT;
 *  - the row's own fields merge by rules 1–3 as before; the person fields come from the side with the newer person
 *    stamp (ties keep local);
 *  - a person-only change from sync is written WITHOUT re-stamping the row and without dirtying it (it is the same
 *    write, only with complete fields: RT C3). From a backup it is re-stamped and dirtied so it reaches the server;
 *  - heal (sync only): if the final person stamp is > 0 and the final person fields differ from the record's (absent
 *    counts as different), the row is re-stamped and dirtied so the server copy regains them. Stamp-0 rows never heal
 *    (a fresh device can't push a guess). A v0.6 device stores the healed copy without re-pushing; two healers push
 *    identical person fields, so it converges.
 * People rows are plain LWW; an incoming tombstone for [PersonEntity.DEFAULT_ID] is applied as not deleted.
 */
class SyncMerger(
    private val db: AppDatabase,
    private val deviceId: String,
    private val specOf: (MedicationEntity) -> ScheduleSpec?,
) {
    data class Outcome(val report: MergeReport, val touchedMedications: Set<String>)

    /**
     * @param markDirty true for a backup restore (the merged rows must reach the other devices later)
     * @param restamp HLC stamp used for rows whose merged value equals neither input (diverged medications, heals,
     *   person stamps of new rows from a v1 restore)
     * @param personForNew person of NEW rows whose record has no person keys (v1 restore); null = [PersonFields.ABSENT]
     */
    suspend fun apply(
        records: List<SyncRecord>, markDirty: Boolean, nowMs: Long, restamp: Long, personForNew: String? = null,
    ): Outcome {
        var applied = 0
        var kept = 0
        var skipped = 0
        val touched = HashSet<String>()
        val ctx = Ctx(markDirty, restamp, personForNew)
        for (r in records) {
            val result: Boolean? = when (r.table) {
                SyncTables.MEDICATION -> applyMedication(r, ctx)?.also { if (it) touched += r.id }
                SyncTables.DOSE -> applyDose(r, markDirty, nowMs, touched)
                SyncTables.PRESCRIPTION -> owned(r, SyncCodec.decodePrescription(r), db.prescriptions().byId(r.id), ctx, Ops(
                    at = { it.updatedAt }, by = { it.updatedBy }, person = { it.personFields() }, withPerson = { e, p -> e.withPerson(p) },
                    tombstone = { copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) },
                    stamped = { e, at, by, dirty -> e.copy(updatedAt = at, updatedBy = by, dirty = dirty) },
                    write = { db.prescriptions().upsert(it) }, dirty = { it.dirty },
                ))
                SyncTables.VITAL -> owned(r, SyncCodec.decodeVital(r), db.vitals().byId(r.id), ctx, Ops(
                    at = { it.updatedAt }, by = { it.updatedBy }, person = { it.personFields() }, withPerson = { e, p -> e.withPerson(p) },
                    tombstone = { copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) },
                    stamped = { e, at, by, dirty -> e.copy(updatedAt = at, updatedBy = by, dirty = dirty) },
                    write = { db.vitals().upsert(it) }, dirty = { it.dirty },
                ))
                SyncTables.INSTRUCTION -> owned(r, SyncCodec.decodeInstruction(r), db.instructions().byId(r.id), ctx, Ops(
                    at = { it.updatedAt }, by = { it.updatedBy }, person = { it.personFields() }, withPerson = { e, p -> e.withPerson(p) },
                    tombstone = { copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) },
                    stamped = { e, at, by, dirty -> e.copy(updatedAt = at, updatedBy = by, dirty = dirty) },
                    write = { db.instructions().upsert(it) }, dirty = { it.dirty },
                ))
                SyncTables.APPOINTMENT -> owned(r, SyncCodec.decodeAppointment(r), db.appointments().byId(r.id), ctx, Ops(
                    at = { it.updatedAt }, by = { it.updatedBy }, person = { it.personFields() }, withPerson = { e, p -> e.withPerson(p) },
                    tombstone = { copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) },
                    stamped = { e, at, by, dirty -> e.copy(updatedAt = at, updatedBy = by, dirty = dirty) },
                    write = { db.appointments().upsert(it) }, dirty = { it.dirty },
                ))
                SyncTables.PERSON -> applyPerson(r, markDirty)
                else -> null
            }
            when (result) {
                true -> applied++
                false -> kept++
                null -> skipped++
            }
        }
        return Outcome(MergeReport(applied = applied, keptLocal = kept, skipped = skipped), touched)
    }

    private class Ctx(val markDirty: Boolean, val restamp: Long, val personForNew: String?) {
        val heal: Boolean get() = !markDirty
    }

    /** Field access for one person-owned entity type. */
    private class Ops<T : Any>(
        val at: (T) -> Long,
        val by: (T) -> String,
        val person: (T) -> PersonFields,
        val withPerson: (T, PersonFields) -> T,
        val tombstone: T.() -> T,
        val stamped: (T, Long, String, Boolean) -> T,
        val write: suspend (T) -> Unit,
        val dirty: (T) -> Boolean,
    )

    /** The person fields an incoming record stands for (see the class comment). [decoded] null = unreadable tombstone. */
    private fun <T : Any> incomingPerson(r: SyncRecord, decoded: T?, local: T?, ops: Ops<T>, ctx: Ctx): PersonFields? {
        if (decoded == null) return null
        if (SyncCodec.hasPerson(r)) return ops.person(decoded)
        if (local == null && ctx.personForNew != null) return PersonFields(ctx.personForNew, "", ctx.restamp, deviceId)
        return PersonFields.ABSENT
    }

    /** What the record itself says (absent keys = [PersonFields.ABSENT]), for the heal check. */
    private fun <T : Any> recordPerson(r: SyncRecord, decoded: T, ops: Ops<T>): PersonFields =
        if (SyncCodec.hasPerson(r)) ops.person(decoded) else PersonFields.ABSENT

    /** Final person fields: incoming only when strictly newer (ties keep local). */
    private fun resolve(local: PersonFields?, incoming: PersonFields?): PersonFields? = when {
        local == null -> incoming
        incoming == null -> local
        incoming.newerThan(local) -> incoming
        else -> local
    }

    /** Plain LWW rows with person fields. @return true applied, false kept local, null unreadable. */
    private suspend fun <T : Any> owned(r: SyncRecord, decoded: T?, local: T?, ctx: Ctx, ops: Ops<T>): Boolean? {
        // A tombstone whose payload we can't read still deletes the row we have.
        val incoming = decoded ?: if (r.deleted && local != null) local.tombstoneOf(ops) else return null
        val inPerson = incomingPerson(r, decoded, local, ops, ctx)
        val localPerson = local?.let(ops.person)
        val finalPerson = resolve(localPerson, inPerson) ?: ops.person(incoming)
        val rowWins = MergeRules.wins(local?.let(ops.at), local?.let(ops.by), r.updatedAt, r.updatedBy)
        val base = if (rowWins) incoming else local!!
        return finish(r, decoded, local, base, rowWins, rowWins, finalPerson, ctx, ops)
    }

    private fun <T : Any> T.tombstoneOf(ops: Ops<T>): T = ops.tombstone(this)

    /**
     * Writes [base] with [finalPerson]. [rowChanged]: the row's own fields come from the record (or a diverged merge);
     * [rowFromRecord] decides the dirty flag as before rule 6 (markDirty).
     */
    private suspend fun <T : Any> finish(
        r: SyncRecord, decoded: T?, local: T?, base: T, rowChanged: Boolean, rowFromRecord: Boolean,
        finalPerson: PersonFields, ctx: Ctx, ops: Ops<T>, diverged: Boolean = false,
    ): Boolean {
        val personChanged = local != null && finalPerson != ops.person(local)
        val heal = ctx.heal && decoded != null && finalPerson.personAt > 0 && finalPerson != recordPerson(r, decoded, ops)
        if (!rowChanged && !personChanged && !heal) return false
        var row = ops.withPerson(base, finalPerson)
        row = when {
            heal || diverged -> ops.stamped(row, ctx.restamp, deviceId, true)
            rowChanged -> ops.stamped(row, ops.at(row), ops.by(row), if (rowFromRecord) ctx.markDirty else true)
            // Person-only change: same write with complete fields (sync), or a restore that must reach the server.
            ctx.markDirty -> ops.stamped(row, ctx.restamp, deviceId, true)
            else -> ops.stamped(row, ops.at(row), ops.by(row), local?.let(ops.dirty) ?: false)
        }
        ops.write(row)
        return true
    }

    private val medOps = Ops<MedicationEntity>(
        at = { it.updatedAt }, by = { it.updatedBy }, person = { it.personFields() }, withPerson = { e, p -> e.withPerson(p) },
        tombstone = { this }, stamped = { e, at, by, dirty -> e.copy(updatedAt = at, updatedBy = by, dirty = dirty) },
        write = { db.medications().upsert(it) }, dirty = { it.dirty },
    )

    /** @return true applied, false kept local, null unreadable. */
    private suspend fun applyMedication(r: SyncRecord, ctx: Ctx): Boolean? {
        val local = db.medications().byId(r.id)
        val decoded = SyncCodec.decodeMedication(r)
        val incoming = decoded
            ?: if (r.deleted && local != null) local.copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) else return null
        val inPerson = incomingPerson(r, decoded, local, medOps, ctx)
        val finalPerson = resolve(local?.personFields(), inPerson) ?: incoming.personFields()
        // Rules 1–3 on the row's own fields only: the person fields never make a merge "diverge".
        val m = MergeRules.mergeMedication(local, local?.let { incoming.withPerson(it.personFields()) } ?: incoming) {
            runCatching { specOf(it) }.getOrNull()
        }
        val base = m?.row ?: local!!
        return finish(r, decoded, local, base, rowChanged = m != null, rowFromRecord = m != null && !m.diverged,
            finalPerson = finalPerson, ctx = ctx, ops = medOps, diverged = m?.diverged == true)
    }

    /** People: plain LWW. The default person can't be deleted (an incoming tombstone for it is applied as live). */
    private suspend fun applyPerson(r: SyncRecord, markDirty: Boolean): Boolean? {
        val local = db.people().byId(r.id)
        val decoded = SyncCodec.decodePerson(r)
            ?: if (r.deleted && local != null) local.copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) else return null
        val incoming = if (decoded.id == PersonEntity.DEFAULT_ID) decoded.copy(deleted = false) else decoded
        if (!MergeRules.wins(local?.updatedAt, local?.updatedBy, r.updatedAt, r.updatedBy)) return false
        db.people().upsert(incoming.copy(dirty = markDirty))
        return true
    }

    private suspend fun applyDose(r: SyncRecord, markDirty: Boolean, nowMs: Long, touched: MutableSet<String>): Boolean? {
        val local = db.doses().byId(r.id)
        val incoming = SyncCodec.decodeDose(r)
            ?: if (r.deleted && local != null) local.copy(deleted = true, updatedAt = r.updatedAt, updatedBy = r.updatedBy) else return null
        if (incoming.medicationId.isBlank()) return null
        val merged = MergeRules.mergeDose(local, incoming, nowMs, markDirty) ?: return false
        if (local != null) {
            db.doses().upsert(merged.copy(plannedAt = local.plannedAt.takeIf { DoseLogic.isAsNeeded(local) } ?: merged.plannedAt))
        } else {
            val free = freeSlot(merged) ?: return null
            db.doses().insert(free)
        }
        touched += merged.medicationId
        return true
    }

    /**
     * New rows must not clash with the (medicationId, plannedAt) unique index. An as-needed row is moved
     * by +1 ms until free (it is a log entry, the millisecond doesn't matter); a scheduled row that clashes
     * is skipped (the slot is already represented locally).
     */
    private suspend fun freeSlot(d: DoseEntity): DoseEntity? {
        if (!DoseLogic.isAsNeeded(d)) return d.takeIf { db.doses().inSlot(d.medicationId, d.plannedAt).isEmpty() }
        var p = d.plannedAt
        repeat(1000) {
            if (db.doses().inSlot(d.medicationId, p).isEmpty()) return d.copy(plannedAt = p)
            p++
        }
        return null
    }
}
