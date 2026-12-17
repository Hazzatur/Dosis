package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.db.PersonEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ring switches, banners and new-person detection (plan §5.1/§6, DECIDED 3/9, RT H8). Synthetic people only. */
class RingChoiceTest {
    private val me = "this-device"
    private val def = PersonEntity(PersonEntity.DEFAULT_ID, name = "Persona Uno", label = "Uno", updatedAt = 5, updatedBy = me)
    private val blankDef = PersonEntity.DEFAULT
    private val dos = PersonEntity("person-dos", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 6, updatedBy = "other-phone")
    private val tres = PersonEntity("person-tres", name = "Niño Prueba", label = "Niño", sortOrder = 2, updatedAt = 7, updatedBy = me)
    private val gone = dos.copy(id = "person-gone", label = "Ido", deleted = true)

    @Test fun visibleHidesOnlyAnEmptyBlankDefaultNextToOthers() {
        assertEquals(listOf(blankDef), RingChoice.visible(listOf(blankDef), defaultOwnsRows = false), "alone: kept")
        assertEquals(listOf(dos), RingChoice.visible(listOf(blankDef, dos), defaultOwnsRows = false))
        assertEquals(listOf(blankDef, dos), RingChoice.visible(listOf(blankDef, dos), defaultOwnsRows = true), "owns rows: kept (rings as Person 1)")
        assertEquals(listOf(def, dos), RingChoice.visible(listOf(def, dos, gone), defaultOwnsRows = false), "named: kept; deleted: never")
    }

    @Test fun switchesOnlyWithSyncMasterOnAndTwoPeople() {
        assertFalse(RingChoice.showSwitches(configured = true, master = true, people = listOf(def)), "one-person household = v0.6 section")
        assertTrue(RingChoice.showSwitches(configured = true, master = true, people = listOf(def, dos)))
        assertFalse(RingChoice.showSwitches(configured = true, master = false, people = listOf(def, dos)), "hidden while the master is off")
        assertFalse(RingChoice.showSwitches(configured = false, master = true, people = listOf(def, dos)), "no sync: always rings")
        assertTrue(RingChoice.ringsHere(dos.id, muted = emptySet()))
        assertFalse(RingChoice.ringsHere(dos.id, muted = setOf(dos.id)))
    }

    @Test fun mutingTheLastRingingPersonIsTheMasterSwitch() {
        val people = listOf(def, dos, tres)
        assertEquals(RingChoice.OffAction.CONFIRM_MUTE, RingChoice.offAction(dos.id, people, muted = emptySet()))
        assertEquals(RingChoice.OffAction.CONFIRM_MUTE, RingChoice.offAction(dos.id, people, muted = setOf(tres.id)))
        assertEquals(RingChoice.OffAction.CONFIRM_MASTER_OFF, RingChoice.offAction(dos.id, people, muted = setOf(def.id, tres.id)))
        // A stale mute of someone who no longer exists doesn't count as "still rings".
        assertEquals(RingChoice.OffAction.CONFIRM_MASTER_OFF, RingChoice.offAction(dos.id, listOf(def, dos), muted = setOf(def.id, "person-gone")))
    }

    @Test fun newPersonFromAnotherDeviceIsAnnouncedOthersAreLearnedQuietly() {
        val people = listOf(def, dos, tres)
        val u = afterBaseline(people, known = emptySet(), muted = emptySet(), configured = true, master = true)
        assertEquals(setOf(def.id, tres.id), u.learn, "default person and people made here")
        assertEquals(listOf(dos), u.announce, "added on another device: rings here, say so (DECIDED 9)")
        // Once acknowledged (known), never again.
        val after = afterBaseline(people, known = setOf(def.id, dos.id, tres.id), muted = emptySet(), configured = true, master = true)
        assertTrue(after.learn.isEmpty() && after.announce.isEmpty())
        // Already muted here: nothing to announce.
        assertTrue(afterBaseline(people, emptySet(), setOf(dos.id), configured = true, master = true).announce.isEmpty())
        // No sync, master off, or a one-person household: learned quietly ("rings here too" would be untrue or no news).
        for ((configured, master, list) in listOf(Triple(false, true, people), Triple(true, false, people), Triple(true, true, listOf(dos)))) {
            val q = afterBaseline(list, emptySet(), emptySet(), configured, master)
            assertTrue(q.announce.isEmpty())
            assertEquals(list.map { it.id }.toSet(), q.learn)
        }
        // A person whose row came from a v0.6-style write (no device) is not news either.
        val legacy = dos.copy(id = "person-legacy", updatedBy = "")
        assertTrue(afterBaseline(listOf(def, legacy), emptySet(), emptySet(), true, true).announce.isEmpty())
    }

    /** Today's rule: the baseline is taken (a fresh pull state doesn't matter any more, AP19). */
    private fun afterBaseline(people: List<PersonEntity>, known: Set<String>, muted: Set<String>, configured: Boolean, master: Boolean) =
        RingChoice.knownUpdate(people, known, muted, me, configured, master, baselineDone = true, fullPullDone = true, authFailed = false)
            .also { assertFalse(it.takeBaseline, "the baseline is taken once") }

    private fun beforeBaseline(people: List<PersonEntity>, known: Set<String>, configured: Boolean, fullPullDone: Boolean?, authFailed: Boolean = false, muted: Set<String> = emptySet()) =
        RingChoice.knownUpdate(people, known, muted, me, configured, master = true, baselineDone = false, fullPullDone = fullPullDone, authFailed = authFailed)

    @Test fun baselineV06UpgradeWaitsForTheFullPullThenLearnsSilently() {
        // A v0.6 phone upgraded to 0.8 (synced, never baselined): the household it already had came from elsewhere.
        val people = listOf(def, dos, tres)
        for (pull in listOf(null, false)) {
            val wait = beforeBaseline(people, known = emptySet(), configured = true, fullPullDone = pull)
            assertEquals(RingChoice.KnownUpdate(emptySet(), emptyList(), takeBaseline = false), wait, "full pull not known done ($pull): wait")
        }
        val done = beforeBaseline(people, known = emptySet(), configured = true, fullPullDone = true)
        assertTrue(done.takeBaseline)
        assertEquals(setOf(def.id, dos.id, tres.id), done.learn, "everyone, made elsewhere or not, learned silently")
        assertTrue(done.announce.isEmpty(), "no 'added on another device' notice after the upgrade")
        // Deleted people are never learned.
        assertEquals(setOf(def.id, dos.id), beforeBaseline(listOf(def, dos, gone), emptySet(), true, true).learn)
    }

    @Test fun baselineAuthFailedNeverTakesIt() {
        val people = listOf(def, dos)
        for (pull in listOf(null, false, true)) {
            val u = beforeBaseline(people, known = emptySet(), configured = true, fullPullDone = pull, authFailed = true)
            assertFalse(u.takeBaseline, "AUTH_FAILED (pull=$pull): no baseline")
            assertTrue(u.learn.isEmpty() && u.announce.isEmpty())
        }
    }

    @Test fun baselineStandaloneIsTakenAtOnce() {
        val people = listOf(def, dos)
        for (pull in listOf(null, false, true)) {
            val u = beforeBaseline(people, known = emptySet(), configured = false, fullPullDone = pull)
            assertTrue(u.takeBaseline, "not configured (pull=$pull): nothing to wait for")
            assertEquals(setOf(def.id, dos.id), u.learn)
            assertTrue(u.announce.isEmpty())
        }
        // Nothing unknown still takes the baseline (an empty learn + the flag).
        val empty = beforeBaseline(listOf(def), known = setOf(def.id), configured = false, fullPullDone = true)
        assertEquals(RingChoice.KnownUpdate(emptySet(), emptyList(), takeBaseline = true), empty)
    }

    @Test fun baselineOn070DeviceLearnsThePendingRestSilently() {
        // 0.7.0 (the user's phone): fully pulled already, known holds some people, one pending noisy notice.
        val u = beforeBaseline(listOf(def, dos, tres), known = setOf(def.id, tres.id), configured = true, fullPullDone = true)
        assertTrue(u.takeBaseline)
        assertEquals(setOf(dos.id), u.learn)
        assertTrue(u.announce.isEmpty())
    }

    @Test fun afterTheBaselineNewPeopleAreAnnouncedAgain() {
        val people = listOf(def, dos, tres)
        val u = RingChoice.knownUpdate(people, setOf(def.id, tres.id), emptySet(), me, configured = true, master = true, baselineDone = true, fullPullDone = true, authFailed = false)
        assertEquals(listOf(dos), u.announce)
        // AP19: a transferred / reconnected phone keeps its baseline; a new full pull doesn't stop today's rule.
        for (pull in listOf(null, false)) {
            val r = RingChoice.knownUpdate(people, setOf(def.id, tres.id), emptySet(), me, true, true, baselineDone = true, fullPullDone = pull, authFailed = false)
            assertEquals(listOf(dos), r.announce, "baseline + configured + not fullPullDone ($pull) → today's rule")
            assertFalse(r.takeBaseline)
        }
        // Muted and default-person rules unchanged after the baseline.
        assertTrue(RingChoice.knownUpdate(people, setOf(def.id, tres.id), setOf(dos.id), me, true, true, true, true, false).announce.isEmpty())
        val defElsewhere = def.copy(updatedBy = "other-phone")
        assertEquals(setOf(def.id), RingChoice.knownUpdate(listOf(defElsewhere, dos), setOf(dos.id), emptySet(), me, true, true, true, true, false).learn)
    }

    @Test fun baselineLearningNeverChangesWhoRingsHere() {
        // RT M2: ringsHere is the safety rule. Learning only adds to knownPeople; muting is never derived from it.
        val people = listOf(def, dos, tres)
        val muted = setOf(tres.id)
        val u = beforeBaseline(people, known = emptySet(), configured = true, fullPullDone = true, muted = muted)
        assertTrue(u.takeBaseline)
        for (p in people) {
            assertEquals(p.id !in muted, RingChoice.ringsHere(p.id, muted), p.id)
        }
        assertEquals(setOf(def.id, dos.id, tres.id), u.learn, "a muted person is learned too, and stays muted")
    }

    @Test fun bannersSayWhenThisDeviceRingsForNobodyOrEveryone() {
        val people = listOf(def, dos)
        assertEquals(RingChoice.Banners(), RingChoice.banners(false, false, true, people, setOf(dos.id), listOf(dos)), "no sync: nothing")
        val one = RingChoice.banners(configured = true, connectedFresh = true, master = true, people = people, muted = setOf(dos.id), announce = emptyList())
        assertEquals(listOf(dos), one.muted)
        assertFalse(one.nobody || one.staleEveryone)
        // Everyone muted with the master on: RT H8 "won't ring for anyone" (not the muted list).
        val nobody = RingChoice.banners(true, true, true, people, setOf(def.id, dos.id), emptyList())
        assertTrue(nobody.nobody)
        assertTrue(nobody.muted.isEmpty())
        // Master off: v0.6's own banner covers it, so no ring banner while fresh.
        assertTrue(RingChoice.banners(true, true, false, people, setOf(dos.id), emptyList()).isEmpty)
        // Stale sync with someone muted (or the master off): rings for everyone until it syncs again.
        val stale = RingChoice.banners(true, false, true, people, setOf(dos.id), emptyList())
        assertTrue(stale.staleEveryone && !stale.nobody && stale.muted.isEmpty())
        assertTrue(RingChoice.banners(true, false, false, people, emptySet(), emptyList()).staleEveryone)
        assertFalse(RingChoice.banners(true, false, true, people, emptySet(), emptyList()).staleEveryone)
        // The new-person notice never names someone already muted.
        assertEquals(listOf(dos), RingChoice.banners(true, true, true, people, emptySet(), listOf(dos)).announce)
        assertTrue(RingChoice.banners(true, true, true, people, setOf(dos.id), listOf(dos)).announce.isEmpty())
    }

    @Test fun settingsStaleLineUsesTheEveryoneVariantWhenAnyoneIsMuted() {
        val people = listOf(def, dos)
        assertEquals(RingChoice.StaleLine.NONE, RingChoice.staleLine(stale = false, master = false, people = people, muted = setOf(dos.id)))
        assertEquals(RingChoice.StaleLine.EVERYONE, RingChoice.staleLine(true, true, people, setOf(dos.id)))
        assertEquals(RingChoice.StaleLine.EVERYONE, RingChoice.staleLine(true, false, people, setOf(dos.id)))
        assertEquals(RingChoice.StaleLine.MASTER_OFF, RingChoice.staleLine(true, false, people, emptySet()), "v0.6 text")
        assertEquals(RingChoice.StaleLine.MASTER_OFF, RingChoice.staleLine(true, false, listOf(def), setOf(def.id)), "one person: v0.6")
        assertEquals(RingChoice.StaleLine.NONE, RingChoice.staleLine(true, true, people, emptySet()))
    }

    @Test fun serverVersionRules() {
        assertTrue(PeopleServerRules.supportsPeople("0.7.0"))
        assertTrue(PeopleServerRules.supportsPeople("0.7.1-dev"))
        assertTrue(PeopleServerRules.supportsPeople("0.10.0"))
        assertTrue(PeopleServerRules.supportsPeople("1.0"))
        assertFalse(PeopleServerRules.supportsPeople("0.6.0"))
        assertFalse(PeopleServerRules.supportsPeople("0.4.0"))
        assertFalse(PeopleServerRules.supportsPeople("?"))
        assertFalse(PeopleServerRules.supportsPeople(null))
        assertFalse(PeopleServerRules.supportsPeople(""))
        assertEquals(PeopleSupport.NO_SYNC, PeopleServerRules.decide(false, false, null, null))
        assertEquals(PeopleSupport.SUPPORTED, PeopleServerRules.decide(true, true, "0.6.0", "0.6.0"), "an accepted person record wins")
        assertEquals(PeopleSupport.OLD_SERVER, PeopleServerRules.decide(true, false, "0.6.0", "0.7.0"), "the fresh /info wins")
        assertEquals(PeopleSupport.SUPPORTED, PeopleServerRules.decide(true, false, "0.7.0", "0.6.0"), "updated since connect (RT H7)")
        assertEquals(PeopleSupport.SUPPORTED, PeopleServerRules.decide(true, false, null, "0.7.0"))
        assertEquals(PeopleSupport.UNREACHABLE, PeopleServerRules.decide(true, false, null, "0.6.0"))
        assertEquals(PeopleSupport.UNREACHABLE, PeopleServerRules.decide(true, false, null, null))
        assertEquals(true to false, PeopleServerRules.afterRun(setOf("person", "medication"), emptySet(), false, true))
        assertEquals(false to true, PeopleServerRules.afterRun(setOf("medication"), setOf("person"), false, false))
        assertEquals(false to true, PeopleServerRules.afterRun(emptySet(), emptySet(), false, true), "nothing about people: unchanged")
    }
}
