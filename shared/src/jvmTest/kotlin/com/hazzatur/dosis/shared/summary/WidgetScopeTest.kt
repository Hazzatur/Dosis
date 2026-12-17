package com.hazzatur.dosis.shared.summary

import com.hazzatur.dosis.shared.MutableClock
import com.hazzatur.dosis.shared.People
import com.hazzatur.dosis.shared.at
import com.hazzatur.dosis.shared.dailyRx
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.doseAt
import com.hazzatur.dosis.shared.importFor
import com.hazzatur.dosis.shared.memoryDb
import com.hazzatur.dosis.shared.ms
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.seedPeople
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan v0.7 §5.3 (W), DECIDED 8: the widget shows only the people this device rings for; Take only for a
 * single-person slot (and the write accepts exactly what was offered); a mixed slot offers nothing; connected with the
 * master switch off or everyone muted → "won't ring for anyone"; one person behaves as v0.6. Synthetic data only.
 */
class WidgetScopeTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 7))
    private var scope = RingScope.ALL
    private val repo = DosisRepository(db, "phone", clock, ringScope = { scope })
    private val slot8 = ms(14, 8)
    private val everyone = setOf(PersonEntity.DEFAULT_ID, People.UNO, People.DOS)

    @AfterTest fun close() = db.close()

    private fun now() = clock.instant.toEpochMilliseconds()
    private suspend fun read(takeOn: Boolean = true, lockOn: Boolean = false) = WidgetSnapshot.read(repo, takeOn, lockOn, now())
    private fun connected(muted: Set<String> = emptySet(), master: Boolean = true) =
        RingScope(connectedFresh = true, master = master, muted = muted, livePeople = everyone)

    /** Uno: Testamol at 08:00; Dos: Placebina at 08:00. Now 08:01. */
    private suspend fun twoPeopleAt8() = run {
        repo.seedPeople()
        val uno = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        val dos = repo.importFor(People.DOS, dailyRx("Dos rx", "Placebina", "08:00", strength = "5 mg")).second
        clock.instant = at(14, 8, 1)
        uno to dos
    }

    @Test fun everyoneRingsSoAMixedSlotShowsBothPeopleWithoutTake() = runTest {
        val (uno, dos) = twoPeopleAt8()
        val s = read()
        assertEquals(NextSlot.State.DUE_NOW, s.slot.state)
        assertEquals(2, s.slot.items.size)
        assertFalse(s.nobody)
        assertEquals(listOf(People.UNO, People.DOS), s.groups.map { it.personId })
        assertEquals(listOf("Testamol"), s.groups[0].items.map { it.name })
        assertEquals(listOf("Placebina"), s.groups[1].items.map { it.name })
        assertNull(s.offer, "a mixed slot never offers Take")
        // The write agrees: the two people's ids together are refused.
        val ids = listOf(repo.doseAt(uno, slot8).id, repo.doseAt(dos, slot8).id)
        assertNull(repo.takeSlotIfExactly(slot8, ids))
    }

    @Test fun scopedToOnePersonShowsOnlyThemAndTakesOnlyTheirDose() = runTest {
        val (uno, dos) = twoPeopleAt8()
        scope = connected(muted = setOf(People.DOS))
        val s = read()
        assertEquals(listOf("Testamol"), s.slot.items.map { it.name }, "Dos is muted here: not on the widget")
        assertEquals(listOf(People.UNO), s.groups.map { it.personId })
        val offer = assertNotNull(s.offer, "Uno's slot is single-person")
        assertEquals(slot8, offer.plannedAt)
        assertEquals(listOf(repo.doseAt(uno, slot8).id), offer.ids)

        // The tap's write takes exactly the offer, never Dos's dose at the same minute.
        assertNotNull(repo.takeSlotIfExactly(offer.plannedAt, offer.ids))
        assertEquals(DoseStatus.TAKEN, db.doses().byId(repo.doseAt(uno, slot8).id)!!.status)
        assertEquals(DoseStatus.PLANNED, db.doses().byId(repo.doseAt(dos, slot8).id)!!.status)
        // Fresh look after the write: nothing due for Uno, no offer (a second tap would be stale).
        val after = read()
        assertEquals(NextSlot.State.UPCOMING, after.slot.state)
        assertNull(after.offer)
    }

    @Test fun twoMedicinesOfOnePersonAreOneSlotWithOneTake() = runTest {
        val (uno, _) = twoPeopleAt8()
        val uno2 = repo.importFor(People.UNO, dailyRx("Uno rx 2", "Placebina", "08:00", strength = "10 mg")).second
        scope = connected(muted = setOf(People.DOS))
        val offer = assertNotNull(read().offer)
        assertEquals(listOf(repo.doseAt(uno, slot8).id, repo.doseAt(uno2, slot8).id).sorted(), offer.ids)
        assertEquals(2, offer.count)
        assertNotNull(repo.takeSlotIfExactly(offer.plannedAt, offer.ids))
    }

    @Test fun connectedWithTheMasterOffOrEveryoneMutedRingsForNobody() = runTest {
        twoPeopleAt8()
        scope = connected(master = false)
        read().let {
            assertTrue(it.nobody)
            assertNull(it.offer)
            assertTrue(it.slot.items.isEmpty())
        }
        scope = connected(muted = everyone)
        assertTrue(read().nobody)
        // Not connected (or sync stale): everyone rings, whatever the master switch says.
        scope = RingScope(connectedFresh = false, master = false, livePeople = everyone)
        read().let {
            assertFalse(it.nobody)
            assertEquals(2, it.slot.items.size)
        }
        // One person muted out of two: not "nobody".
        scope = connected(muted = setOf(People.UNO))
        read().let {
            assertFalse(it.nobody)
            assertEquals(listOf(People.DOS), it.groups.map { g -> g.personId })
        }
    }

    @Test fun anUnknownPersonRingsEvenWhenMutedAndMakesTheSlotMixed() = runTest {
        val (uno, dos) = twoPeopleAt8()
        // Dos's medicine now points at a person this device doesn't know (e.g. added on a phone not synced yet).
        db.medications().upsert(dos.copy(personId = "person-ghost"))
        scope = connected(muted = setOf(People.DOS, "person-ghost"))
        val s = read()
        assertEquals(listOf(People.UNO, "person-ghost"), s.groups.map { it.personId }, "unknown people ring (fail-open), after the known ones")
        assertNull(s.offer)
        assertEquals(DoseStatus.PLANNED, db.doses().byId(repo.doseAt(uno, slot8).id)!!.status)
    }

    @Test fun takeRulesOfV06StillHold() = runTest {
        twoPeopleAt8()
        scope = connected(muted = setOf(People.DOS))
        assertNull(read(takeOn = false).offer, "switch off")
        assertNull(read(lockOn = true).offer, "app lock on")
        // A twice-daily medicine of Uno's: at 20:01 its 08:00 dose was never logged → needs a look → open the app.
        repo.importFor(People.UNO, dailyRx("Uno rx 2", "Placebina", "08:00", "20:00", strength = "10 mg"))
        clock.instant = at(14, 20, 1)
        val s = read()
        assertTrue(s.slot.needsAttentionCount > 0)
        assertNull(s.offer)
    }

    /** One person (the default, nothing connected): the same summary and offer as v0.6's computation. */
    @Test fun onePersonBehavesAsV06() = runTest {
        val med = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx", "Testamol", "08:00")).second
        repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx 2", "Placebina", "08:00", strength = "5 mg"))
        clock.instant = at(14, 8, 1)
        val now = now()
        val s = read()

        // v0.6 WidgetData.snapshot, verbatim.
        val day = 24 * 60 * 60_000L
        val doses = db.doses().range(now - 2 * day, now + day) + db.doses().upcoming(now, 64)
        val meds = db.medications().all()
        val v06Slot = NextSlot.of(doses, meds, now)
        val sameMed = v06Slot.items.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
        val nextAny = doses.filter { !it.deleted && it.status == DoseStatus.PLANNED && !DoseLogic.isAsNeeded(it) && it.plannedAt > now }
            .minOfOrNull { it.plannedAt }
        val v06Offer = WidgetTake.offer(v06Slot, sameMed, db.doses().pendingInSlot(slot8), meds, true, false, now, nextAny)

        assertEquals(v06Slot, s.slot)
        assertEquals(assertNotNull(v06Offer), s.offer)
        assertEquals(2, v06Offer.count)
        assertFalse(s.nobody)
        assertEquals(listOf(PersonEntity.DEFAULT_ID), s.groups.map { it.personId })
        assertEquals(PersonEntity.DEFAULT_ID, s.people.first().id, "the default person is always there for its label")
        assertNotNull(repo.takeSlotIfExactly(s.offer!!.plannedAt, s.offer!!.ids))
        assertEquals(DoseStatus.TAKEN, db.doses().byId(repo.doseAt(med, slot8).id)!!.status)
    }

    @Test fun aRingScopeErrorFailsOpen() = runTest {
        twoPeopleAt8()
        val failing = DosisRepository(db, "phone", clock, ringScope = { error("boom") })
        val s = WidgetSnapshot.read(failing, takeButtonOn = true, appLockOn = false, nowMs = now())
        assertFalse(s.nobody)
        assertEquals(2, s.slot.items.size)
    }

    @Test fun groupsFollowTheGivenOrderThenFirstSeen() {
        fun item(med: String) = NextSlot.Item(med, med, "", 1.0, "tablet", "$med@1")
        val slot = NextSlot(NextSlot.State.DUE_NOW, 1000L, listOf(item("a"), item("b"), item("c"), item("d")), 0)
        val meds = listOf("a" to "p2", "b" to "x", "c" to "p1", "d" to "p2").map { (id, p) ->
            com.hazzatur.dosis.shared.db.MedicationEntity(
                id = id, prescriptionId = "rx", name = id, scheduleJson = "{}", createdAt = 0, updatedAt = 0, updatedBy = "", personId = p,
            )
        }
        val g = WidgetScope.groups(slot, meds, listOf("p1", "p2"))
        assertEquals(listOf("p1", "p2", "x"), g.map { it.personId })
        assertEquals(listOf("a", "d"), g[1].items.map { it.medicationId })
        assertNull(WidgetScope.singlePerson(slot, meds))
        assertEquals("p2", WidgetScope.singlePerson(slot.copy(items = listOf(item("a"), item("d"))), meds))
        assertNull(WidgetScope.singlePerson(slot.copy(items = emptyList()), meds))
    }
}
