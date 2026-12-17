package com.hazzatur.dosis.shared.sync

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlin.time.Instant

/**
 * Pure merge rules shared by sync and backup restore (docs: plan "Merge & sync rules").
 *
 * 1. Last write wins on (updatedAt, updatedBy), compared lexicographically; equal keys are a no-op.
 * 2. Generated PLANNED doses carry (0, "") and are never pushed, so any user record beats them, and a
 *    later undo (fresh stamp) beats an older TAKEN. See [isGenerated] for how v0.1 rows are adopted.
 * 3. Medications: `deleted` is sticky; `stoppedAt` is the earliest non-null value unless the other side
 *    is a resume (see [mergeMedication]); otherwise last write wins.
 * 5. Device-local dose fields are derived after every apply ([withLocalFields]).
 *
 * ## Generated vs user PLANNED rows (and v0.1 data)
 * Since v0.2 a generated row is written as `updatedAt = 0, updatedBy = "", dirty = false`, and every user
 * action (take, skip, unknown, undo, as-needed log) writes a fresh HLC stamp with `dirty = true`.
 * So [isGenerated] is simply "PLANNED with updatedAt == 0".
 *
 * v0.1 wrote generated rows with a real stamp and `dirty = true`, exactly like a v0.2 undo that has not
 * been pushed yet: no field tells them apart. The rule used:
 *  - Reconciliation does not need to tell them apart: it manages the existence of EVERY PLANNED row
 *    (see `Reconciler`) and never touches stamps, so the upgrade changes nothing by itself.
 *  - Before a database first exchanges data with another copy (first sync, or a restore), every dirty
 *    real-stamped PLANNED row is adopted as generated (`DosisRepository.adoptLegacyPlannedDoses`).
 *    This is sound because until then no stamp of this device ever left it: an undo only has to beat
 *    copies of the TAKEN it reverts, and before the first sync no such copy exists (backups are restored
 *    with "restore never un-logs" semantics anyway). After adoption, legacy rows lose to any logged dose
 *    from another device that imported the same prescription (same stable ids), as they must.
 *  - "Has exchanged data" = some row is clean with a real stamp (pushed or pulled) or was written by
 *    another device. v0.1 and local-only v0.2 never produce such a row, so adoption keeps running until
 *    the first real exchange and then stops for good; genuine undos made after that keep their stamps
 *    and propagate.
 */
object MergeRules {

    /** a > b on (updatedAt, updatedBy). */
    fun newer(aAt: Long, aBy: String, bAt: Long, bBy: String): Boolean =
        aAt > bAt || (aAt == bAt && aBy > bBy)

    fun isGenerated(d: DoseEntity): Boolean = d.status == DoseStatus.PLANNED && d.updatedAt == 0L

    /**
     * @return the row to write, or null to keep [local] unchanged.
     * Device-local fields of the result are derived by [withLocalFields].
     */
    fun mergeDose(local: DoseEntity?, incoming: DoseEntity, nowMs: Long, markDirty: Boolean): DoseEntity? {
        val wins = when {
            local == null -> !isGenerated(incoming)
            isGenerated(local) -> !isGenerated(incoming)
            else -> newer(incoming.updatedAt, incoming.updatedBy, local.updatedAt, local.updatedBy)
        }
        if (!wins) return null
        return withLocalFields(incoming.copy(dirty = markDirty), local, nowMs)
    }

    /**
     * Rule 5: `nextAlertAt = plannedAt` if PLANNED, not deleted and in the future, else null;
     * `alertCount` resets when the status changes.
     */
    fun withLocalFields(applied: DoseEntity, local: DoseEntity?, nowMs: Long): DoseEntity {
        val ring = applied.status == DoseStatus.PLANNED && !applied.deleted && applied.plannedAt > nowMs
        val sameStatus = local != null && local.status == applied.status
        return applied.copy(
            nextAlertAt = if (ring) applied.plannedAt else null,
            alertCount = if (sameStatus) local.alertCount else 0,
        )
    }

    /** Result of a medication merge. [diverged]: the merged row equals neither input, so it must be re-stamped and pushed. */
    data class MedMerge(val row: MedicationEntity, val diverged: Boolean)

    /**
     * Rule 3. The row with the newer key wins field by field, then:
     *  - `deleted` = either side deleted (sticky: nothing un-deletes a medication);
     *  - `stoppedAt` = the earliest non-null value, unless one side is a RESUME of the other's stop:
     *    `stoppedAt == null`, `effectiveFrom >= other.stoppedAt`, and written after that stop
     *    (`updatedAt > other.stoppedAt`, so an old backup with a future effectiveFrom can't un-stop).
     *    A winning resume also brings its schedule (the re-anchored spec belongs to the resume).
     * @return null when nothing changes locally.
     */
    fun mergeMedication(local: MedicationEntity?, incoming: MedicationEntity, spec: (MedicationEntity) -> ScheduleSpec?): MedMerge? {
        if (local == null) return MedMerge(incoming, diverged = false)
        val incomingWins = newer(incoming.updatedAt, incoming.updatedBy, local.updatedAt, local.updatedBy)
        if (!incomingWins && incoming.updatedAt == local.updatedAt && incoming.updatedBy == local.updatedBy) return null
        val winner = if (incomingWins) incoming else local
        val loser = if (incomingWins) local else incoming

        var merged = winner.copy(deleted = winner.deleted || loser.deleted)
        merged = when {
            isResumeOf(winner, loser, spec) -> merged.copy(stoppedAt = null)
            isResumeOf(loser, winner, spec) -> merged.copy(stoppedAt = null, scheduleJson = loser.scheduleJson)
            else -> merged.copy(stoppedAt = listOfNotNull(winner.stoppedAt, loser.stoppedAt).minOrNull())
        }
        val sameAsWinner = merged.copy(dirty = winner.dirty) == winner
        if (!incomingWins && sameAsWinner) return null // local already is the answer
        // The caller sets `dirty` (and re-stamps a diverged row).
        return MedMerge(merged, diverged = !sameAsWinner)
    }

    private fun isResumeOf(resumer: MedicationEntity, stopper: MedicationEntity, spec: (MedicationEntity) -> ScheduleSpec?): Boolean {
        val stop = stopper.stoppedAt ?: return false
        if (resumer.stoppedAt != null) return false
        val from: Instant = spec(resumer)?.effectiveFrom ?: return false
        return from.toEpochMilliseconds() >= stop && resumer.updatedAt > stop
    }

    /** Plain last-write-wins for prescriptions, vitals, instructions and appointments. */
    fun wins(localAt: Long?, localBy: String?, inAt: Long, inBy: String): Boolean =
        localAt == null || newer(inAt, inBy, localAt, localBy ?: "")
}
