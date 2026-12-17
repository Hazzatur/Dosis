package com.hazzatur.dosis.shared.reminders

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity

/**
 * Which people this device rings for (plan v0.7 §5.1, DECIDED 3/9). Pure and fail-open:
 *
 *     ringsFor(p) = !connectedFresh || (master && (p ∉ muted || p is not a live known person))
 *
 *  - [connectedFresh]: today's `isConnected()` (sync configured, token OK, synced < 24 h). A stale or broken sync
 *    rings for everyone, as v0.6 did.
 *  - [master]: "Reminders on this device" (device-local, as in v0.6).
 *  - [muted]: device-local `ringMutedPeople` (never synced, not in backups). A person added on another device rings
 *    here until muted here (DECIDED 9), because the list is an exclusion list.
 *  - [livePeople]: ids of the people that exist and aren't deleted. A dose whose person is unknown, deleted or
 *    missing rings even when muted; a dose whose medicine is unknown always rings.
 *
 * Filters (ViewFilter) never feed this. Read once per operation, outside write transactions; any error → [ALL].
 */
data class RingScope(
    val connectedFresh: Boolean,
    val master: Boolean,
    val muted: Set<String> = emptySet(),
    val livePeople: Set<String> = emptySet(),
) {
    /** Whether a dose of [personId] rings here; null = the medicine (so the person) is unknown → rings. */
    fun ringsFor(personId: String?): Boolean =
        personId == null || !connectedFresh || (master && (personId !in muted || personId !in livePeople))

    fun ringsFor(med: MedicationEntity?): Boolean = ringsFor(med?.personId)

    /** Whether [dose] rings here, with [medsById] holding (at least) its medicine. */
    fun ringsFor(dose: DoseEntity, medsById: Map<String, MedicationEntity>): Boolean = ringsFor(medsById[dose.medicationId])

    /** True when this device rings for none of [people] (banner / widget "won't ring for anyone"). */
    fun ringsForNobody(people: Collection<String>): Boolean = people.isNotEmpty() && people.none { ringsFor(it) }

    /** Everything rings ([ringsFor] is always true). */
    val isAll: Boolean get() = !connectedFresh

    companion object {
        /** Ring for everyone: the default, and the answer to any error. */
        val ALL = RingScope(connectedFresh = false, master = true)
    }
}
