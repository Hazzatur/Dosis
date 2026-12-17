package com.hazzatur.dosis.web

import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.AlertPlan
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.sync.CatchUpNotices
import com.hazzatur.dosis.sync.CommonSyncController

/**
 * THE adapter between the web reminder engine and the alert rules (package Y's `AlertPlan` in :shared, plus the
 * sync controller's catch-up pull and "Reminders on this device"): the engine calls nothing else to decide what rings.
 * Recipe per wake (notes-Y): collect → for each catch-up slot pull first, re-check, then ring with the catch-up copy
 * and post it on Today → close what was handled or superseded → next wake = repo.nextAlertAt().
 *
 * v0.7 (plan §5.4, DECIDED 5): a slot rings as one card + one notification per person, scoped to the people this
 * browser rings for (`repo.alertPendingInSlot`, RingScope wired in [wireRingScope]); a card's Take logs exactly the
 * dose ids it shows (`takeShown`). Grouping = Android's reminders/PersonSlots rules.
 */
class WebAlertPlan(
    private val repo: DosisRepository,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val sync: () -> CommonSyncController?,
) {
    /** One slot that rings: every still-pending dose planned at [plannedAt]. */
    data class Slot(val plannedAt: Long, val doses: List<DoseEntity>, val catchUp: Boolean)

    /**
     * One person's part of a ringing slot. [key] = person id, or [UNKNOWN_KEY] when the medicine is unknown here.
     * [ids]: exactly the doses shown (Take logs these). [single]: the household has ≤ 1 live person (v0.6 words).
     */
    data class PersonPart(
        val plannedAt: Long,
        val key: String,
        val label: String,
        val ids: List<String>,
        val names: List<String>,
        val single: Boolean,
    )

    /** When something must ring next (dose, snooze end or re-alert), or null. Re-arms future doses (as Android). */
    suspend fun nextAt(): Long? = repo.nextAlertAt()

    /**
     * Doses due now, grouped by slot, oldest first. Persists the alert bookkeeping (re-alerts, cap, superseded) even
     * when this tab doesn't ring (same as Android). A catch-up slot is checked against the server first.
     */
    suspend fun collectDue(): List<Slot> {
        val s = settings.current()
        val plan = AlertPlan.collect(repo, DosisRepository.AlertPolicy(realertEveryMinutes = s.realertMinutes, maxAlerts = s.maxAlerts))
        val out = ArrayList<Slot>()
        for (slot in plan.slots) {
            if (slot.catchUp) {
                sync()?.pullBeforeCatchUp()
                if (shouldClose(slot.plannedAt)) continue
                CatchUpNotices.post(slot.plannedAt)
            }
            out += Slot(slot.plannedAt, slot.doses, slot.catchUp)
        }
        return out
    }

    /**
     * The people who alert now in [slot], one part each, in display order. Each part shows that person's doses of the
     * minute that ring here. [numbered] = the "Person 1" words. [everyone]: every person with doses ringing here in
     * the minute, not only those alerting now (a refused card re-reads its person).
     */
    suspend fun parts(slot: Slot, numbered: (Int) -> String, everyone: Boolean = false): List<PersonPart> {
        val pending = repo.alertPendingInSlot(slot.plannedAt)
        if (pending.isEmpty()) return emptyList()
        val meds = db.medications().all().associateBy { it.id }
        // Labels must never block a reminder: unreadable people → "?" labels.
        val people = runCatching { repo.everyoneShown() }.getOrElse { logError("people_unavailable", it); emptyList() }
        val alerting = slot.doses.map { keyOf(it, meds) }.toSet()
        val single = people.count { !it.deleted } <= 1
        return group(pending, meds, people).filter { everyone || it.first in alerting }.map { (key, doses) ->
            val label = if (key == UNKNOWN_KEY) PersonLabel.UNKNOWN else PersonLabel.display(people.firstOrNull { it.id == key }, people, numbered)
            PersonPart(slot.plannedAt, key, label, doses.map { it.id }, doses.mapNotNull { meds[it.medicationId]?.name }.distinct(), single)
        }
    }

    /** True when the slot's alarm can go: every dose ringing here handled (here or elsewhere) or superseded. */
    suspend fun shouldClose(plannedAt: Long): Boolean = shouldClose(plannedAt, null)

    /** As [shouldClose] for one person's part ([key] null = the whole minute). */
    suspend fun shouldClose(plannedAt: Long, key: String?): Boolean {
        val all = repo.alertPendingInSlot(plannedAt)
        val pending = if (key == null || all.isEmpty()) all else {
            val meds = db.medications().all().associateBy { it.id }
            all.filter { keyOf(it, meds) == key }
        }
        val byMed = pending.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
        return AlertPlan.shouldClose(pending, byMed, repo.nowMs())
    }

    /** Drops Today's catch-up cards whose slot was handled or superseded. */
    suspend fun pruneCatchUps() {
        CatchUpNotices.retainOnly(CatchUpNotices.slots.value.filterNot { shouldClose(it) }.toSet())
    }

    /** False only while sync is connected and "Reminders on this device" is off. */
    suspend fun ringsHere(): Boolean = sync()?.ringsOnThisDevice() ?: true

    /** Take exactly the shown doses. Null = refused (they now span 2+ people): nothing was written. */
    suspend fun takeShown(ids: List<String>): List<DoseEntity>? = repo.takeShown(ids)

    /** Snooze one person's part ([key] = [UNKNOWN_KEY]: the whole minute, as Android). */
    suspend fun snooze(plannedAt: Long, key: String) {
        repo.snoozeSlot(plannedAt, settings.current().snoozeMinutes, key.takeIf { it != UNKNOWN_KEY })
    }

    /** Extends open-ended schedules (Android does this on start and daily). */
    suspend fun extendHorizons() = repo.extendHorizons()

    companion object {
        const val UNKNOWN_KEY = "?"

        fun keyOf(dose: DoseEntity, meds: Map<String, MedicationEntity>): String = meds[dose.medicationId]?.personId ?: UNKNOWN_KEY

        /** Known people in display order (deleted ones included), then ids unknown here, then [UNKNOWN_KEY]. */
        fun group(pending: List<DoseEntity>, meds: Map<String, MedicationEntity>, people: List<PersonEntity>): List<Pair<String, List<DoseEntity>>> {
            val rank = PersonLabel.ordered(people).withIndex().associate { (i, p) -> p.id to i }
            return pending.groupBy { keyOf(it, meds) }.toList().sortedWith(
                compareBy<Pair<String, List<DoseEntity>>>(
                    { if (it.first == UNKNOWN_KEY) 2 else if (it.first in rank) 0 else 1 },
                    { rank[it.first] ?: Int.MAX_VALUE },
                    { it.first },
                ),
            )
        }

        /**
         * Which people this browser rings for (plan §5.1, androidApp DosisApp's recipe). The repository turns any
         * error into [RingScope.ALL] (fail-open).
         */
        fun wireRingScope(repo: DosisRepository, settings: SettingsStore, connected: suspend () -> Boolean) {
            repo.ringScope = {
                val s = settings.current()
                RingScope(
                    connectedFresh = connected(),
                    master = s.remindersOnThisDevice,
                    muted = s.ringMutedPeople,
                    livePeople = repo.livePersonIds(),
                )
            }
        }
    }
}
