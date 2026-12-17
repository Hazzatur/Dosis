package com.hazzatur.dosis.desktop.engine

import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.PersonLabel

/** One person's part of a slot. [key] = the person id, or [PersonSlots.UNKNOWN_KEY] when the medicine isn't known here. */
data class PersonGroup(val key: String, val person: PersonEntity?, val doses: List<DoseEntity>)

/**
 * Per-person grouping of a slot (plan v0.7 §5.4, DECIDED 5), the same rules as Android's reminders/PersonSlots:
 * known people in display order ([PersonLabel.ordered], deleted ones included), then person ids unknown here (they
 * show "?"), then the doses whose medicine is unknown ([UNKNOWN_KEY], "?" too). Pure.
 */
object PersonSlots {
    const val UNKNOWN_KEY = "?"

    fun keyOf(dose: DoseEntity, meds: Map<String, MedicationEntity>): String = meds[dose.medicationId]?.personId ?: UNKNOWN_KEY

    /** The person id for repository calls (`snoozeSlot`); null for [UNKNOWN_KEY] and for the person-free notification. */
    fun personIdOf(key: String?): String? = key?.takeIf { it != UNKNOWN_KEY }

    fun group(pending: List<DoseEntity>, meds: Map<String, MedicationEntity>, people: List<PersonEntity>): List<PersonGroup> {
        if (pending.isEmpty()) return emptyList()
        val byId = people.associateBy { it.id }
        val rank = PersonLabel.ordered(people).withIndex().associate { (i, p) -> p.id to i }
        return pending.groupBy { keyOf(it, meds) }
            .map { (key, doses) -> PersonGroup(key, byId[key], doses) }
            .sortedWith(
                compareBy<PersonGroup>(
                    { if (it.key == UNKNOWN_KEY) 2 else if (it.key in rank) 0 else 1 },
                    { rank[it.key] ?: Int.MAX_VALUE },
                    { it.key },
                ),
            )
    }

    /** The household has at most one live person: Take keeps its v0.6 words ("Take all"), as on Android. */
    fun single(people: List<PersonEntity>): Boolean = people.count { !it.deleted } <= 1

    /** The group's label ("Uno", "Person 1", "?"); [numbered] gives the fallback words. */
    fun label(group: PersonGroup, people: List<PersonEntity>, numbered: (Int) -> String): String =
        if (group.key == UNKNOWN_KEY) PersonLabel.UNKNOWN else PersonLabel.display(group.person, people, numbered)
}

/**
 * Which people this computer rings for (plan v0.7 §5.1, the same recipe as androidApp's DosisApp): connected and
 * fresh, "Reminders on this device", the device-local mute list, the live people. The repository turns any error into
 * [RingScope.ALL] (fail-open), so nothing here guards.
 */
object DesktopRingScope {
    fun wire(repo: DosisRepository, settings: SettingsStore, connected: suspend () -> Boolean) {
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
