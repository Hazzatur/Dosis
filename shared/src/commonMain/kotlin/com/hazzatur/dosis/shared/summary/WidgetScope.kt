package com.hazzatur.dosis.shared.summary

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.reminders.RingScope

/**
 * The home-screen widget in a multi-person household (plan v0.7 §5.3, DECIDED 8). Pure: no clock, no I/O.
 *
 * - The widget shows only the people this device rings for: [meds] filters the medicines by the [RingScope] BEFORE
 *   [NextSlot.of] (which stays unchanged and ignores doses whose medicine it isn't given).
 * - When sync is fresh and this device rings for none of the household's people (master switch off, or everyone
 *   muted), [nobody] is true: the widget says so instead of looking fine with "Nothing scheduled" (RT H8).
 * - The Take button ([offer]) shows only when the due slot is ONE person's; a slot with two people's doses offers
 *   nothing (open the app). The pending list it compares with is that person's pending in the slot, exactly what
 *   [com.hazzatur.dosis.shared.repo.DosisRepository.takeSlotIfExactly] compares at write time.
 *
 * With one person (or a stale/unconfigured sync: [RingScope.isAll]) everything rings, so the widget behaves as v0.6.
 * Filters (the view filter of Today/Meds) never feed this.
 */
object WidgetScope {
    /** One person's part of the slot. [personId] is the medicine's person (possibly unknown on this device). */
    data class Group(val personId: String, val items: List<NextSlot.Item>)

    /** The medicines whose doses ring here. Pass the result to [NextSlot.of]. */
    fun meds(all: List<MedicationEntity>, scope: RingScope): List<MedicationEntity> =
        if (scope.isAll) all else all.filter { scope.ringsFor(it) }

    /** True when the widget must say "This device won't ring for anyone." ([livePeople] = the household's people). */
    fun nobody(scope: RingScope, livePeople: Collection<String>): Boolean = scope.ringsForNobody(livePeople)

    /**
     * The slot's items grouped by person, people in [order] (display order: `PersonLabel.ordered`), people missing from
     * it after them in first-seen order. Items keep [NextSlot]'s order inside a group.
     * @param meds the medicines [slot] was built from (every item's medicine is among them).
     */
    fun groups(slot: NextSlot, meds: List<MedicationEntity>, order: List<String>): List<Group> {
        val personOf = meds.associate { it.id to it.personId }
        val byPerson = LinkedHashMap<String, MutableList<NextSlot.Item>>()
        for (item in slot.items) {
            val p = personOf[item.medicationId] ?: continue
            byPerson.getOrPut(p) { mutableListOf() } += item
        }
        val rank = order.withIndex().associate { (i, id) -> id to i }
        return byPerson.entries
            .withIndex()
            .sortedBy { rank[it.value.key] ?: (order.size + it.index) }
            .map { Group(it.value.key, it.value.value) }
    }

    /** The one person whose doses make up [slot], or null when it is empty or mixes people. */
    fun singlePerson(slot: NextSlot, meds: List<MedicationEntity>): String? {
        val personOf = meds.associate { it.id to it.personId }
        val people = slot.items.map { personOf[it.medicationId] }.toSet()
        return people.singleOrNull()
    }

    /**
     * [WidgetTake.offer] for a household: null when [nobody] or when the due slot isn't exactly one person's.
     * @param slot the scoped summary (built from [meds]`(all, scope)`).
     * @param slotPendingAll the PLANNED live doses at the slot's time, every person (`db.doses().pendingInSlot`).
     * @param allMeds every medication, deleted ones included (`db.medications().everything()`): a pending dose counts as
     *   the person's when its medicine is theirs, as in `takeSlotIfExactly`.
     */
    fun offer(
        slot: NextSlot?,
        sameMed: Map<String, List<DoseEntity>>,
        slotPendingAll: List<DoseEntity>,
        allMeds: List<MedicationEntity>,
        takeButtonOn: Boolean,
        appLockOn: Boolean,
        nowMs: Long,
        nextAnyAt: Long? = null,
        nobody: Boolean = false,
    ): WidgetTake.Offer? {
        if (nobody || slot == null) return null
        val person = singlePerson(slot, allMeds) ?: return null
        val personOf = allMeds.associate { it.id to it.personId }
        val pending = slotPendingAll.filter { personOf[it.medicationId] == person }
        return WidgetTake.offer(slot, sameMed, pending, allMeds, takeButtonOn, appLockOn, nowMs, nextAnyAt)
    }
}
