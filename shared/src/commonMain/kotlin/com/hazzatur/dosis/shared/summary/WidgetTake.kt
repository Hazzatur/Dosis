package com.hazzatur.dosis.shared.summary

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState

/**
 * When the home-screen widget may show its optional Take button (v0.6, off by default). Pure: no clock, no I/O.
 *
 * The button logs one whole slot with one tap, so it shows ONLY in the plain case; everything else opens the app,
 * where the user sees back-fill, "I took it at…", per-dose Take and the too-close warning:
 * - the switch is on and the app lock is off;
 * - [NextSlot] is DUE_NOW and nothing needs a look (no not-logged / superseded dose in the last 24 h);
 * - every due dose is in ONE slot (same planned time), PLANNED, scheduled (never as-needed) and DUE or OVERDUE
 *   (never NOT_LOGGED), of a medicine that is neither deleted nor stopped;
 * - the doses still pending in that slot are exactly the due doses (no other medicine hides in it);
 * - taking now is not too close to the next dose of any due medicine, judged on that medicine's FULL dose list
 *   (the widget's window is truncated: redteam M1).
 *
 * The same function runs at render time and again in the tap callback with fresh data; the write itself
 * ([com.hazzatur.dosis.shared.repo.DosisRepository.takeSlotIfExactly]) re-checks the ids in one transaction.
 */
object WidgetTake {
    /** An offer is never trusted for longer than this: the widget re-renders at [Offer.validUntil] at the latest. */
    const val MAX_VALID_MS: Long = 2 * 60 * 60_000L

    /**
     * @property plannedAt the slot's planned time (epoch ms).
     * @property ids the slot's dose ids, sorted. The callback passes them back; never names.
     * @property validUntil when this offer must be recomputed: the earliest of the moment the too-close warning
     *   starts, the next dose of any due medicine, the next scheduled dose of any medicine and now + [MAX_VALID_MS].
     */
    data class Offer(val plannedAt: Long, val ids: List<String>, val validUntil: Long) {
        val count: Int get() = ids.size
    }

    /**
     * @param slot the widget's summary (null = data could not be read).
     * @param sameMed for every medicine in [slot]: ALL its live dose rows (`db.doses().forMedication(id)`).
     * @param slotPending the PLANNED, live doses at the slot's planned time, all medicines
     *   (`db.doses().pendingInSlot(slot.atMs)`).
     * @param meds every medication (deleted ones included or not: both are handled).
     * @param nextAnyAt the earliest planned time after [nowMs] of any scheduled PLANNED dose (another medicine may
     *   become due then, which makes two slots); null when unknown.
     * @return the offer, or null = no Take button (the whole widget opens the app).
     */
    fun offer(
        slot: NextSlot?,
        sameMed: Map<String, List<DoseEntity>>,
        slotPending: List<DoseEntity>,
        meds: List<MedicationEntity>,
        takeButtonOn: Boolean,
        appLockOn: Boolean,
        nowMs: Long,
        nextAnyAt: Long? = null,
    ): Offer? {
        if (!takeButtonOn || appLockOn) return null
        if (slot == null || slot.state != NextSlot.State.DUE_NOW || slot.needsAttentionCount != 0) return null
        val plannedAt = slot.atMs ?: return null
        if (plannedAt > nowMs || slot.items.isEmpty()) return null
        val dueIds = slot.items.map { it.doseId }
        if (dueIds.toSet().size != dueIds.size) return null

        val medById = meds.associateBy { it.id }
        var validUntil = nowMs + MAX_VALID_MS
        if (nextAnyAt != null && nextAnyAt > nowMs) validUntil = minOf(validUntil, nextAnyAt)

        for (item in slot.items) {
            val med = medById[item.medicationId] ?: return null
            if (med.deleted || med.stoppedAt != null) return null
            val live = sameMed[item.medicationId]?.filter { !it.deleted && it.medicationId == med.id } ?: return null
            val dose = live.firstOrNull { it.id == item.doseId } ?: return null
            if (DoseLogic.isAsNeeded(dose) || dose.status != DoseStatus.PLANNED || dose.plannedAt != plannedAt) return null
            val state = DoseLogic.classify(live, nowMs)[dose.id]
            if (state != DoseState.DUE && state != DoseState.OVERDUE) return null
            if (DoseLogic.tooCloseToNextWarning(dose, live, nowMs) != null) return null
            // Same "next" as tooCloseToNextWarning: the next PLANNED scheduled dose of this medicine.
            val next = live.filter { it.status == DoseStatus.PLANNED && !DoseLogic.isAsNeeded(it) && it.plannedAt > dose.plannedAt }
                .minOfOrNull { it.plannedAt }
            if (next != null) {
                val warnFrom = next - (next - dose.plannedAt) / 2
                validUntil = minOf(validUntil, warnFrom, next)
            }
        }

        val pending = slotPending
            .filter { !it.deleted && it.status == DoseStatus.PLANNED && it.plannedAt == plannedAt }
            .map { it.id }
            .sorted()
        val sortedIds = dueIds.sorted()
        if (pending != sortedIds) return null
        if (validUntil <= nowMs) return null
        return Offer(plannedAt, sortedIds, validUntil)
    }
}
