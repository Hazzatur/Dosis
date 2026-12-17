package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * DECIDED 5 / RT C1 / RT C4: one tap never logs two people's doses; a Take logs exactly what it showed; the legacy
 * "take the whole slot" refuses a mixed slot. Two people with doses at the same minute (08:00).
 */
class TakeShownTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 7))
    private var scope = RingScope.ALL
    private val repo = DosisRepository(db, "phone", clock, ringScope = { scope })

    @AfterTest fun close() = db.close()

    private suspend fun twoPeopleAt8() = run {
        repo.seedPeople()
        val uno = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        val uno2 = repo.importFor(People.UNO, dailyRx("Uno rx 2", "Placebina", "08:00", strength = "5 mg")).second
        val dos = repo.importFor(People.DOS, dailyRx("Dos rx", "Testamol", "08:00")).second
        clock.instant = at(14, 8, 1)
        Triple(uno, uno2, dos)
    }

    private suspend fun status(id: String) = db.doses().byId(id)!!.status

    @Test fun takeShownLogsExactlyTheShownIdsOfOnePerson() = runTest {
        val (uno, uno2, dos) = twoPeopleAt8()
        val slot = ms(14, 8)
        val u1 = repo.doseAt(uno, slot).id
        val u2 = repo.doseAt(uno2, slot).id
        val d1 = repo.doseAt(dos, slot).id

        // A card / notification for Uno that showed only Testamol: Placebina stays pending (it wasn't shown).
        val prev = assertNotNull(repo.takeShown(listOf(u1)))
        assertEquals(listOf(u1), prev.map { it.id })
        assertEquals(DoseStatus.PLANNED, prev.single().status, "previous rows, for undo")
        assertEquals(DoseStatus.TAKEN, status(u1))
        assertEquals(DoseStatus.PLANNED, status(u2))
        assertEquals(DoseStatus.PLANNED, status(d1))

        // Already logged: nothing to write, not a refusal.
        assertEquals(emptyList(), repo.takeShown(listOf(u1)))
        // Ids spanning two people: refused, nothing written.
        assertNull(repo.takeShown(listOf(u2, d1)))
        assertEquals(DoseStatus.PLANNED, status(u2))
        assertEquals(DoseStatus.PLANNED, status(d1))
        // Even when one of them is already logged (the shown set itself is mixed).
        assertNull(repo.takeShown(listOf(u1, d1)))
        assertEquals(DoseStatus.PLANNED, status(d1))
        // Unknown ids are ignored.
        assertEquals(listOf(d1), repo.takeShown(listOf(d1, "nope@1"))!!.map { it.id })
        assertTrue(db.doses().byId(d1)!!.dirty)
        assertNull(db.doses().byId(d1)!!.nextAlertAt)
    }

    /** RT C1: filter = Dos, phone scope = Uno; Take all on Dos's card logs exactly Dos's ids. */
    @Test fun aCardTakesItsOwnPersonsIdsWhateverTheDeviceScope() = runTest {
        val (uno, uno2, dos) = twoPeopleAt8()
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.DOS), livePeople = setOf(People.UNO, People.DOS, PersonEntity.DEFAULT_ID))
        val slot = ms(14, 8)
        val dosCard = listOf(repo.doseAt(dos, slot).id)
        assertEquals(dosCard, repo.takeShown(dosCard)!!.map { it.id })
        assertEquals(DoseStatus.PLANNED, status(repo.doseAt(uno, slot).id))
        assertEquals(DoseStatus.PLANNED, status(repo.doseAt(uno2, slot).id))
    }

    @Test fun legacyTakeAllRefusesAMixedSlotAndTakesASinglePersonSlot() = runTest {
        val (uno, uno2, dos) = twoPeopleAt8()
        val slot = ms(14, 8)
        assertNull(repo.takeAllInSlotOrNull(slot))
        assertEquals(emptyList(), repo.takeAllInSlot(slot))
        assertTrue(db.doses().pendingInSlot(slot).size == 3, "nothing written")

        repo.takeShown(listOf(repo.doseAt(dos, slot).id))
        val taken = repo.takeAllInSlot(slot).map { it.id }.toSet()
        assertEquals(setOf(repo.doseAt(uno, slot).id, repo.doseAt(uno2, slot).id), taken)
        assertTrue(db.doses().pendingInSlot(slot).isEmpty())
    }

    @Test fun takeSlotIfExactlyComparesAgainstThatPersonsPendingOnly() = runTest {
        val (uno, uno2, dos) = twoPeopleAt8()
        val slot = ms(14, 8)
        val u = listOf(repo.doseAt(uno, slot).id, repo.doseAt(uno2, slot).id)
        val d = listOf(repo.doseAt(dos, slot).id)
        assertNull(repo.takeSlotIfExactly(slot, u.take(1)), "Uno has two pending doses: one id is stale")
        assertNull(repo.takeSlotIfExactly(slot, u + d), "two people: never")
        assertEquals(d, repo.takeSlotIfExactly(slot, d)!!.map { it.id })
        assertEquals(u.sorted(), repo.takeSlotIfExactly(slot, u)!!.map { it.id }.sorted())
        assertNull(repo.takeSlotIfExactly(slot, u), "second tap writes nothing")
    }

    @Test fun onePersonBehavesExactlyAsV06() = runTest {
        val a = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx", "Testamol", "08:00")).second
        val b = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx2", "Placebina", "08:00")).second
        clock.instant = at(14, 8, 1)
        val slot = ms(14, 8)
        val ids = listOf(repo.doseAt(a, slot).id, repo.doseAt(b, slot).id)
        assertEquals(ids.sorted(), repo.takeAllInSlot(slot).map { it.id }.sorted())
        repo.restore(ids.map { db.doses().byId(it)!!.copy(status = DoseStatus.PLANNED, actualAt = null) })
        assertEquals(ids.sorted(), repo.takeShown(ids)!!.map { it.id }.sorted())
    }

    @Test fun pendingAndSnoozeFollowTheDeviceScope() = runTest {
        val (uno, uno2, dos) = twoPeopleAt8()
        val slot = ms(14, 8)
        assertEquals(3, repo.alertPendingInSlot(slot).size)
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.UNO), livePeople = setOf(People.UNO, People.DOS, PersonEntity.DEFAULT_ID))
        assertEquals(listOf(repo.doseAt(dos, slot).id), repo.alertPendingInSlot(slot).map { it.id })

        repo.snoozeSlot(slot, 10)
        val until = clock.instant.toEpochMilliseconds() + 10 * 60_000L
        assertEquals(until, repo.doseAt(dos, slot).nextAlertAt)
        assertEquals(slot, repo.doseAt(uno, slot).nextAlertAt, "a muted person's dose keeps its own bookkeeping")

        scope = RingScope.ALL
        repo.snoozeSlot(slot, 5, personId = People.UNO)
        val until5 = clock.instant.toEpochMilliseconds() + 5 * 60_000L
        assertEquals(until5, repo.doseAt(uno, slot).nextAlertAt)
        assertEquals(until5, repo.doseAt(uno2, slot).nextAlertAt)
        assertEquals(until, repo.doseAt(dos, slot).nextAlertAt, "per-person snooze leaves the other person alone")
    }

    @Test fun aThrowingScopeRingsForEveryone() = runTest {
        val repo2 = DosisRepository(db, "phone", clock, ringScope = { error("datastore broken") })
        repo.seedPeople()
        repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00"))
        repo.importFor(People.DOS, dailyRx("Dos rx", "Testamol", "08:00"))
        clock.instant = at(14, 8, 1)
        assertEquals(RingScope.ALL, repo2.currentRingScope())
        assertEquals(2, repo2.alertPendingInSlot(ms(14, 8)).size)
        assertEquals(2, repo2.collectDueAlerts().values.flatten().size)
    }
}
