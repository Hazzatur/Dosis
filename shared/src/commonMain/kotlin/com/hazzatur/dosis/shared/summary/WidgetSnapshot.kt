package com.hazzatur.dosis.shared.summary

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository

/**
 * What the home-screen widget shows, read from the database as it is now. Used to render AND by the widget's Take
 * callback with fresh data (the callback writes only if this offers the same slot and ids again).
 *
 * @property slot the summary of the people this device rings for ([WidgetScope.meds] before [NextSlot.of]).
 * @property offer the Take button, or null (see [WidgetScope.offer]).
 * @property groups [slot]'s items per person, in display order (the widget puts each person's label first).
 * @property nobody this device rings for none of the household's people (the widget says so, without Take).
 * @property people everyone known here, tombstones included, in display order (for labels).
 */
data class WidgetSnapshot(
    val slot: NextSlot,
    val offer: WidgetTake.Offer?,
    val groups: List<WidgetScope.Group>,
    val nobody: Boolean,
    val people: List<PersonEntity>,
) {
    companion object {
        private const val DAY_MS = 24 * 60 * 60_000L

        /**
         * Reads the scoped summary and the Take offer at [nowMs]. The ring scope is read once, outside any transaction
         * (it fails open: any error = everyone rings = everyone shows). The too-close check uses each due medicine's
         * FULL dose list (the window below is truncated: v0.6 redteam M1). Throws on database errors (callers catch).
         */
        suspend fun read(repo: DosisRepository, takeButtonOn: Boolean, appLockOn: Boolean, nowMs: Long): WidgetSnapshot {
            val db = repo.db
            val scope = repo.currentRingScope()
            val people = repo.everyone()
            val nobody = WidgetScope.nobody(scope, repo.livePersonIds())
            val doses = db.doses().range(nowMs - 2 * DAY_MS, nowMs + DAY_MS) + db.doses().upcoming(nowMs, 64)
            val meds = WidgetScope.meds(db.medications().all(), scope)
            val slot = NextSlot.of(doses, meds, nowMs)
            val at = slot.atMs
            val offer = if (
                !nobody && takeButtonOn && !appLockOn && at != null &&
                slot.state == NextSlot.State.DUE_NOW && slot.needsAttentionCount == 0 &&
                WidgetScope.singlePerson(slot, meds) != null
            ) {
                val sameMed = slot.items.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
                // Any medicine's next dose (also people this device doesn't ring for): only makes the offer expire sooner.
                val nextAny = doses
                    .filter { !it.deleted && it.status == DoseStatus.PLANNED && !DoseLogic.isAsNeeded(it) && it.plannedAt > nowMs }
                    .minOfOrNull { it.plannedAt }
                WidgetScope.offer(
                    slot, sameMed, db.doses().pendingInSlot(at), db.medications().everything(),
                    takeButtonOn, appLockOn, nowMs, nextAny, nobody,
                )
            } else {
                null
            }
            return WidgetSnapshot(slot, offer, WidgetScope.groups(slot, meds, people.map { it.id }), nobody, people)
        }
    }
}
