package com.hazzatur.dosis.shared.repo

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What the UI should offer for a dose right now. Derived, never stored. */
enum class DoseState {
    /** In the future. */
    UPCOMING,
    /** Due now (planned time passed, next dose of this med not yet due). Take / Skip allowed. */
    DUE,
    /** Same as DUE but more than [DoseLogic.LATE_AFTER] past. Still takeable. */
    OVERDUE,
    /**
     * Never logged, and the next dose of the same medication is already due.
     * Only back-filling ("I took it at…", "not taken", "not sure") is offered: never "take now",
     * so the app can't lead to a double dose.
     */
    NOT_LOGGED,
    TAKEN,
    SKIPPED,
    UNKNOWN,
}

object DoseLogic {
    val LATE_AFTER: Duration = 60.minutes

    /** Marker in the id of as-needed (PRN) dose rows: "$medId@prn-$uuid". */
    const val PRN_MARKER = "@prn-"

    /** As-needed doses are ad-hoc log entries, not part of the schedule. */
    fun isAsNeeded(d: DoseEntity): Boolean = d.id.contains(PRN_MARKER)

    /**
     * Amount for [d]: a logged dose's snapshot (what was logged), else [med]'s current amount
     * (PLANNED doses, and logged rows with no snapshot).
     */
    fun amountOf(d: DoseEntity, med: MedicationEntity): Double =
        d.amount?.takeIf { d.status != DoseStatus.PLANNED } ?: med.doseAmount

    /** Unit for [d], paired with [amountOf]: the snapshot's unit when the amount is a snapshot, else [med]'s current unit. */
    fun unitOf(d: DoseEntity, med: MedicationEntity): String =
        if (d.status != DoseStatus.PLANNED && d.amount != null) d.amountUnit ?: med.doseUnit else med.doseUnit

    /**
     * The amount snapshot rule, applied to [d] AFTER its status was set:
     *  - PLANNED: no snapshot (cleared), so an undo never keeps a stale amount;
     *  - logged and already has a snapshot: kept (re-logging a dose doesn't rewrite what was logged);
     *  - logged without one: [med]'s current amount and unit (unchanged when [med] is unknown).
     */
    fun withSnapshot(d: DoseEntity, med: MedicationEntity?): DoseEntity = when {
        d.status == DoseStatus.PLANNED -> if (d.amount == null && d.amountUnit == null) d else d.copy(amount = null, amountUnit = null)
        d.amount != null -> d
        med == null -> d
        else -> d.copy(amount = med.doseAmount, amountUnit = med.doseUnit)
    }

    /** Counts for one calendar day. As-needed doses never count as scheduled (they have their own count). */
    data class DayTally(val total: Int, val taken: Int, val due: Int, val asNeededTaken: Int)

    /**
     * Tally one day's doses with their [DoseState]s: [DayTally.total]/[DayTally.taken]/[DayTally.due] count
     * scheduled doses only (due = not UPCOMING); as-needed doses only add to [DayTally.asNeededTaken] when TAKEN
     * (and not deleted), so a PRN log never changes the day's adherence ratio.
     */
    fun tally(day: List<Pair<DoseEntity, DoseState>>): DayTally {
        val scheduled = day.filterNot { isAsNeeded(it.first) }
        return DayTally(
            total = scheduled.size,
            taken = scheduled.count { it.second == DoseState.TAKEN },
            due = scheduled.count { it.second != DoseState.UPCOMING },
            asNeededTaken = day.count { isAsNeeded(it.first) && it.first.status == DoseStatus.TAKEN && !it.first.deleted },
        )
    }

    fun asNeededId(medicationId: String, uuid: String) = "$medicationId$PRN_MARKER$uuid"

    /**
     * @param doses all doses of ONE medication, any order. As-needed rows get their status state and
     *   never make a scheduled dose NOT_LOGGED.
     * @return state per dose id.
     */
    fun classify(doses: List<DoseEntity>, nowMs: Long): Map<String, DoseState> {
        val sorted = doses.sortedBy { it.plannedAt }
        // Latest planned time that is already due, for this medication (scheduled doses only).
        val latestDue = sorted.lastOrNull { it.plannedAt <= nowMs && !isAsNeeded(it) }?.plannedAt
        return sorted.associate { d ->
            d.id to when (d.status) {
                DoseStatus.TAKEN -> DoseState.TAKEN
                DoseStatus.SKIPPED -> DoseState.SKIPPED
                DoseStatus.UNKNOWN -> DoseState.UNKNOWN
                DoseStatus.PLANNED -> when {
                    d.plannedAt > nowMs -> DoseState.UPCOMING
                    latestDue != null && d.plannedAt < latestDue -> DoseState.NOT_LOGGED
                    nowMs - d.plannedAt > LATE_AFTER.inWholeMilliseconds -> DoseState.OVERDUE
                    else -> DoseState.DUE
                }
            }
        }
    }

    /**
     * Warn when taking a dose now would put it too close to the next planned dose
     * of the same medication (less than half the usual spacing).
     * @return minutes until the next dose if a warning is warranted, else null.
     */
    fun tooCloseToNextWarning(dose: DoseEntity, sameMed: List<DoseEntity>, nowMs: Long): Long? {
        if (isAsNeeded(dose)) return null
        val sorted = sameMed.filter { (it.status == DoseStatus.PLANNED && !isAsNeeded(it)) || it.id == dose.id }.sortedBy { it.plannedAt }
        val idx = sorted.indexOfFirst { it.id == dose.id }
        if (idx < 0) return null
        val next = sorted.getOrNull(idx + 1) ?: return null
        val spacing = next.plannedAt - dose.plannedAt
        if (spacing <= 0) return null
        val untilNext = next.plannedAt - nowMs
        return if (untilNext < spacing / 2) (untilNext / 60_000).coerceAtLeast(0) else null
    }
}
