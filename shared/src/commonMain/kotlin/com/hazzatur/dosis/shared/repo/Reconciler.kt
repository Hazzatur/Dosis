package com.hazzatur.dosis.shared.repo

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.schedule.DoseExpander
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlin.time.Instant

/**
 * Planned-dose reconciliation (merge rule 6) as a pure function of one medication row and its dose rows.
 *
 * Ownership of dose rows:
 *  - TAKEN / SKIPPED / UNKNOWN rows (and as-needed rows) are history: never changed here.
 *  - PLANNED rows are owned by the schedule. Reconciliation only flips their `deleted` flag (and the
 *    device-local `nextAlertAt` / `alertCount`); it never changes `updatedAt`, `updatedBy` or `dirty`.
 *    This holds for generated rows (updatedAt = 0) and for user-undone PLANNED rows alike: an undo
 *    means "not taken", it is not a reason to keep ringing for a stopped course or an old schedule.
 *
 * The window: rows before `min(effectiveFrom, med.updatedAt)` belong to an earlier version of the
 * schedule (that version is no longer stored), so they are left alone, except that a stop and a delete
 * always win (nothing PLANNED survives after `stoppedAt`, nothing PLANNED survives a delete).
 * `med.updatedAt` is the time of the edit: old rows between the edit and the new first dose are removed
 * too, so picking a later "next dose" never leaves a stray reminder behind. Both values live in the
 * medication row, so every device computes the same result.
 */
object Reconciler {
    data class Plan(
        val insert: List<DoseEntity>,
        val tombstone: List<DoseEntity>,
        val revive: List<DoseEntity>,
        /** Every expected planned instant (epoch ms), ascending. */
        val expected: List<Long>,
    ) {
        val isEmpty get() = insert.isEmpty() && tombstone.isEmpty() && revive.isEmpty()
    }

    fun plan(med: MedicationEntity, spec: ScheduleSpec, rows: List<DoseEntity>, nowMs: Long): Plan {
        val scheduled = rows.filter { it.medicationId == med.id && !DoseLogic.isAsNeeded(it) }
        // Never shrink the horizon below rows that already exist (clock moved back, old schedule).
        val latest = scheduled.filter { it.status == DoseStatus.PLANNED && !it.deleted }.maxOfOrNull { it.plannedAt }
        val horizon = maxOf(nowMs + DoseExpander.OPEN_ENDED_HORIZON.inWholeMilliseconds, latest ?: Long.MIN_VALUE)
        val expected = DoseExpander.plannedFor(spec, med.createdAt, med.stoppedAt, med.deleted, Instant.fromEpochMilliseconds(horizon))
        val expectedById = expected.associateBy { DoseEntity.idFor(med.id, it) }

        val windowStart = when {
            med.deleted -> Long.MIN_VALUE
            else -> spec.effectiveFrom?.let { minOf(it.toEpochMilliseconds(), med.updatedAt) } ?: Long.MIN_VALUE
        }
        val stop = med.stoppedAt

        val tombstone = ArrayList<DoseEntity>()
        val revive = ArrayList<DoseEntity>()
        for (d in scheduled) {
            if (d.status != DoseStatus.PLANNED) continue
            val isExpected = d.id in expectedById
            if (!d.deleted && !isExpected) {
                val owned = med.deleted || d.plannedAt >= windowStart || (stop != null && d.plannedAt > stop)
                if (owned) tombstone += d.copy(deleted = true, nextAlertAt = null)
            } else if (d.deleted && isExpected) {
                revive += d.copy(deleted = false, nextAlertAt = alertFor(d.plannedAt, nowMs), alertCount = 0)
            }
        }
        val ids = rows.mapTo(HashSet()) { it.id }
        val slots = rows.filter { it.medicationId == med.id }.mapTo(HashSet()) { it.plannedAt }
        val insert = expectedById
            .filter { (id, p) -> id !in ids && p !in slots }
            .map { (id, p) -> generated(id, med.id, p, nowMs) }
        return Plan(insert, tombstone, revive, expected)
    }

    /** A machine-made PLANNED row: never pushed, loses against any user record (merge rule 2). */
    fun generated(id: String, medId: String, plannedAt: Long, nowMs: Long) = DoseEntity(
        id = id, medicationId = medId, plannedAt = plannedAt, status = DoseStatus.PLANNED,
        // Past doses never ring: they show up for back-filling instead.
        nextAlertAt = alertFor(plannedAt, nowMs),
        updatedAt = 0L, updatedBy = "", dirty = false,
    )

    fun alertFor(plannedAt: Long, nowMs: Long): Long? = if (plannedAt > nowMs) plannedAt else null
}
