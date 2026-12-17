package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.AlertPlan
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RingScope (plan §5.1): the formula, fail-open cases, and AlertPlan never treating a muted dose as superseded. */
class AlertPlanScopeTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 7))
    private val live = setOf(PersonEntity.DEFAULT_ID, People.UNO, People.DOS)
    private var scope = RingScope.ALL
    private val repo = DosisRepository(db, "phone", clock, ringScope = { scope })
    private val policy = DosisRepository.AlertPolicy(realertEveryMinutes = 10, maxAlerts = 4)

    @AfterTest fun close() = db.close()

    @Test fun ringScopeFormula() {
        val connected = RingScope(connectedFresh = true, master = true, muted = setOf(People.DOS, "person-gone"), livePeople = live)
        assertTrue(connected.ringsFor(People.UNO))
        assertFalse(connected.ringsFor(People.DOS))
        assertTrue(connected.ringsFor("person-gone"), "muted but not a live person (deleted / unknown): rings")
        assertTrue(connected.ringsFor("person-new"), "a person added elsewhere rings until muted here (DECIDED 9)")
        assertTrue(connected.ringsFor(null as String?), "unknown medicine: rings")
        assertTrue(connected.ringsFor(null as MedicationEntity?))

        val stale = connected.copy(connectedFresh = false)
        assertTrue(stale.ringsFor(People.DOS), "stale / not connected: everyone")
        assertTrue(stale.copy(master = false).ringsFor(People.DOS))

        val masterOff = connected.copy(master = false)
        assertFalse(masterOff.ringsFor(People.UNO))
        assertTrue(masterOff.ringsFor(null as String?))
        assertTrue(masterOff.ringsForNobody(listOf(People.UNO, People.DOS)))
        assertTrue(connected.copy(muted = setOf(People.UNO, People.DOS)).ringsForNobody(listOf(People.UNO, People.DOS)))
        assertFalse(connected.ringsForNobody(listOf(People.UNO, People.DOS)))
        assertTrue(RingScope.ALL.isAll)
    }

    private suspend fun twoPeopleAt8() {
        repo.seedPeople()
        repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00"))
        repo.importFor(People.DOS, dailyRx("Dos rx", "Placebina", "08:00"))
        clock.instant = at(14, 8, 0)
    }

    @Test fun dueAlertsAreSplitAndBothGetBookkeeping() = runTest {
        twoPeopleAt8()
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.DOS), livePeople = live)
        val due = repo.collectDueAlertsScoped()
        val slot = ms(14, 8)
        assertEquals(setOf(slot), due.inScope.keys)
        assertEquals(setOf(slot), due.outOfScope.keys)
        val inId = due.inScope.getValue(slot).single().id
        val outId = due.outOfScope.getValue(slot).single().id
        // Same bookkeeping for both: un-muting later never replays this alert.
        for (id in listOf(inId, outId)) {
            val d = db.doses().byId(id)!!
            assertEquals(1, d.alertCount)
            assertEquals(clock.instant.toEpochMilliseconds() + 10 * 60_000L, d.nextAlertAt)
        }
        // The legacy signature returns what rings here.
        clock.instant = at(14, 8, 10)
        assertEquals(listOf(inId), repo.collectDueAlerts().values.flatten().map { it.id })
    }

    @Test fun alertPlanCollectDoesNotCountMutedDosesAsSuperseded() = runTest {
        twoPeopleAt8()
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.DOS), livePeople = live)
        val plan = AlertPlan.collect(repo, policy)
        assertEquals(1, plan.slots.size)
        assertEquals(1, plan.slots.single().doses.size)
        assertTrue(plan.superseded.isEmpty(), "a muted person's dose is not 'not logged'")
        assertEquals(1, plan.outOfScope.size)
        assertEquals(2, plan.updates.size)
        // Nobody muted: one slot with both, like v0.6.
        scope = RingScope.ALL
        clock.instant = at(14, 8, 10)
        val again = AlertPlan.collect(repo, policy)
        assertEquals(2, again.slots.single().doses.size)
        assertTrue(again.outOfScope.isEmpty())
    }

    @Test fun purePlanMatchesTheRepository() = runTest {
        twoPeopleAt8()
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.UNO), livePeople = live)
        val now = clock.instant.toEpochMilliseconds()
        val due = db.doses().dueAlerts(now + AlertPlan.GRACE_MS)
        val byMed = due.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
        val meds = db.medications().all().associateBy { it.id }
        val pure = AlertPlan.plan(due, byMed, now, policy, rings = { scope.ringsFor(it, meds) })
        val real = AlertPlan.collect(repo, policy)
        assertEquals(real.slots.map { s -> s.plannedAt to s.doses.map { it.id } }, pure.slots.map { s -> s.plannedAt to s.doses.map { it.id } })
        assertEquals(real.outOfScope.map { it.id }, pure.outOfScope.map { it.id })
        assertEquals(real.superseded, pure.superseded)
    }

    @Test fun nextAlertAtStaysUnscoped() = runTest {
        twoPeopleAt8()
        clock.instant = at(14, 7)
        scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.UNO, People.DOS), livePeople = live)
        assertEquals(ms(14, 8), repo.nextAlertAt(), "muted doses still wake the device; each alert re-evaluates the scope")
    }
}
