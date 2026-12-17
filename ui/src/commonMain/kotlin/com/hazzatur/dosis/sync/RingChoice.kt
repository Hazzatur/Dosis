package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.db.PersonEntity

/**
 * Pure rules for "which people does this device ring for" in the UI (plan-final §5.1, §6 Sync section, DECIDED 3/9,
 * RT H8). The ringing itself is decided by `RingScope` (shared core, fail-open); these only decide what Settings and
 * Today show and which dialog a switch opens. No I/O; unit-tested in RingChoiceTest.
 */
object RingChoice {
    /**
     * The people the ring switches and banners talk about: the live people, minus the default person while it is
     * blank, owns no live rows and someone else exists (same rule as `DosisRepository.visiblePeople`).
     */
    fun visible(people: List<PersonEntity>, defaultOwnsRows: Boolean): List<PersonEntity> {
        val live = people.filter { !it.deleted }
        if (live.size < 2) return live
        return live.filterNot { it.id == PersonEntity.DEFAULT_ID && it.name.isBlank() && !defaultOwnsRows }
    }

    /**
     * One switch per person shows under "Reminders on this device" only when sync is configured, the master switch is
     * on and 2+ people exist. One-person households see the v0.6 section.
     */
    fun showSwitches(configured: Boolean, master: Boolean, people: List<PersonEntity>): Boolean =
        configured && master && people.size >= 2

    /** Whether the switch of [personId] is on (the list is an exclusion list: DECIDED 9). */
    fun ringsHere(personId: String, muted: Set<String>): Boolean = personId !in muted

    enum class OffAction {
        /** `ring_off_title/body/confirm` → mute that person. */
        CONFIRM_MUTE,

        /** Turning off the last person who still rings = the existing "Stop ringing on this device?" dialog (master off). */
        CONFIRM_MASTER_OFF,
    }

    fun offAction(personId: String, people: List<PersonEntity>, muted: Set<String>): OffAction =
        if (people.all { it.id == personId || it.id in muted }) OffAction.CONFIRM_MASTER_OFF else OffAction.CONFIRM_MUTE

    /**
     * New-person detection (DECIDED 9 notice). @property learn ids to add to `knownPeople` without telling anyone (made
     * here, the default person, or nothing to say); @property announce people added on another device that now ring here;
     * @property takeBaseline write [learn] and the baseline together (`Settings.learnBaseline`, one DataStore edit).
     */
    data class KnownUpdate(val learn: Set<String>, val announce: List<PersonEntity>, val takeBaseline: Boolean = false)

    private val WAIT = KnownUpdate(emptySet(), emptyList())

    /**
     * @param people the [visible] people; @param known `knownPeople`; @param deviceId this device's sync id (a person
     * whose row was last written here was made here); @param master "Reminders on this device".
     * Announces only while sync is configured, the master switch is on, 2+ people exist and the person isn't muted:
     * otherwise "This device rings for this person too" would not be true or not news.
     *
     * v0.8 baseline (item 6, RT M2): a person is news only if it appeared after this device's baseline, the household as
     * this device first fully knows it. Until [baselineDone]:
     *  - configured and the token was refused ([authFailed]) or the full pull isn't known to be done ([fullPullDone]
     *    false or null = not read yet) → wait: learn nothing, announce nothing, no baseline;
     *  - otherwise (standalone, or synced and fully pulled) → learn every visible unknown person silently and take the
     *    baseline ([KnownUpdate.takeBaseline], even with nothing to learn).
     * After the baseline the rule above is unchanged. Never touches muting: [ringsHere] stays the safety rule.
     */
    fun knownUpdate(
        people: List<PersonEntity>,
        known: Set<String>,
        muted: Set<String>,
        deviceId: String,
        configured: Boolean,
        master: Boolean,
        baselineDone: Boolean,
        fullPullDone: Boolean?,
        authFailed: Boolean,
    ): KnownUpdate {
        val unknown = people.filter { !it.deleted && it.id !in known }
        if (!baselineDone) {
            if (configured && (authFailed || fullPullDone != true)) return WAIT
            return KnownUpdate(unknown.mapTo(LinkedHashSet()) { it.id }, emptyList(), takeBaseline = true)
        }
        if (unknown.isEmpty()) return KnownUpdate(emptySet(), emptyList())
        val quiet = !configured || !master || people.size < 2
        val (learn, announce) = unknown.partition { p ->
            quiet || p.id == PersonEntity.DEFAULT_ID || p.updatedBy.isEmpty() || p.updatedBy == deviceId || p.id in muted
        }
        return KnownUpdate(learn.mapTo(LinkedHashSet()) { it.id }, announce)
    }

    /**
     * What Today shows about ringing (U2 renders it; [RingBanners] is a ready-made version).
     * @property nobody `ring_nobody`: master on, but every person is muted (RT H8; master off has `sync_banner_reminders_off`).
     * @property muted `today_banner_muted`: the muted people while sync is fresh and someone still rings.
     * @property staleEveryone `ring_stale_everyone`: sync is configured but not fresh, and this device was set to not ring
     *   for someone: it rings for everyone until it syncs again.
     * @property announce `ring_new_person`, one at a time (first = oldest in display order).
     */
    data class Banners(
        val nobody: Boolean = false,
        val muted: List<PersonEntity> = emptyList(),
        val staleEveryone: Boolean = false,
        val announce: List<PersonEntity> = emptyList(),
    ) {
        val isEmpty: Boolean get() = !nobody && muted.isEmpty() && !staleEveryone && announce.isEmpty()
    }

    fun banners(
        configured: Boolean,
        connectedFresh: Boolean,
        master: Boolean,
        people: List<PersonEntity>,
        muted: Set<String>,
        announce: List<PersonEntity>,
    ): Banners {
        if (!configured) return Banners()
        val mutedLive = people.filter { it.id in muted }
        val nobody = connectedFresh && master && people.isNotEmpty() && mutedLive.size == people.size
        return Banners(
            nobody = nobody,
            muted = if (connectedFresh && master && !nobody) mutedLive else emptyList(),
            staleEveryone = !connectedFresh && (mutedLive.isNotEmpty() || !master),
            announce = announce.filter { it.id !in muted },
        )
    }

    /** Settings' stale line: the "rings for everyone" variant when anyone is muted, else v0.6's (master off only). */
    enum class StaleLine { NONE, MASTER_OFF, EVERYONE }

    fun staleLine(stale: Boolean, master: Boolean, people: List<PersonEntity>, muted: Set<String>): StaleLine = when {
        !stale -> StaleLine.NONE
        people.size >= 2 && people.any { it.id in muted } -> StaleLine.EVERYONE
        !master -> StaleLine.MASTER_OFF
        else -> StaleLine.NONE
    }
}
