package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.reminders.AlertPlan
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** AlertPlan (desktop/web engines) must make exactly the decisions of DosisRepository.collectDueAlerts (Android). */
class AlertPlanTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 5))
    private val repo = DosisRepository(db, "test-device", clock)
    private val policy = DosisRepository.AlertPolicy(realertEveryMinutes = 10, maxAlerts = 4)

    @AfterTest fun close() = db.close()

    private fun dose(med: String, plannedAt: Long, status: DoseStatus = DoseStatus.PLANNED, alertAt: Long? = plannedAt, count: Int = 0) =
        DoseEntity(id = "$med@${plannedAt / 1000}", medicationId = med, plannedAt = plannedAt, status = status, nextAlertAt = alertAt, alertCount = count, updatedAt = 1, updatedBy = "x")

    /** The pure plan at the repository's "now", from the rows the engine would read. */
    private suspend fun purePlan(): AlertPlan.Plan {
        val now = clock.instant.toEpochMilliseconds()
        val due = db.doses().dueAlerts(now + AlertPlan.GRACE_MS)
        val byMed = due.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
        return AlertPlan.plan(due, byMed, now, policy)
    }

    /** Runs both at the current clock and asserts identical writes and slots. */
    private suspend fun stepAndCompare(): AlertPlan.Plan {
        val plan = purePlan()
        // The pure wake time matches what the repository arms (before the write).
        val beforeWake = AlertPlan.nextWakeAt(db.doses().everything(), clock.instant.toEpochMilliseconds())
        assertEquals(repo.nextAlertAt(), beforeWake, "nextWakeAt at ${clock.instant}")
        repo.alertPolicy = policy
        val collected = repo.collectDueAlerts()
        assertEquals(collected.keys.toList(), plan.slots.map { it.plannedAt }, "slots at ${clock.instant}")
        assertEquals(collected.mapValues { e -> e.value.map { it.id }.sorted() }, plan.slots.associate { s -> s.plannedAt to s.doses.map { it.id }.sorted() })
        val rows = db.doses().everything().associateBy { it.id }
        for (u in plan.updates) {
            val r = rows.getValue(u.id)
            assertEquals(u.nextAlertAt, r.nextAlertAt, "nextAlertAt of ${u.id}")
            assertEquals(u.alertCount, r.alertCount, "alertCount of ${u.id}")
            assertFalse(r.dirty && !u.dirty, "bookkeeping never marks rows dirty")
        }
        return plan
    }

    @Test fun pureplanMatchesRepositoryOverADayWithASuspend() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        // 06:00 Med B rings on time, then re-alerts until the cap.
        clock.instant = Instant.fromEpochMilliseconds(ms(12, 6) + 5_000)
        val first = stepAndCompare()
        assertEquals(listOf(ms(12, 6)), first.slots.map { it.plannedAt })
        assertFalse(first.slots.single().catchUp)
        assertFalse(first.slots.single().isRealert)
        for (i in 1..3) {
            clock.instant = Instant.fromEpochMilliseconds(ms(12, 6, 10 * i) + 1_000)
            val p = stepAndCompare()
            assertTrue(p.slots.single().isRealert)
            assertFalse(p.slots.single().catchUp, "an on-time re-alert is not a catch-up")
        }
        // After 4 alerts the 06:00 dose is quiet; the computer sleeps until 22:30: everything before the 22:00 slot of
        // each medicine is superseded (never rung), the 22:00 slot (Med A + Med B) rings once, as a catch-up.
        clock.instant = Instant.fromEpochMilliseconds(ms(12, 22, 30))
        val woke = stepAndCompare()
        assertEquals(listOf(ms(12, 22)), woke.slots.map { it.plannedAt })
        assertEquals(2, woke.slots.single().doses.size)
        assertTrue(woke.slots.single().catchUp)
        assertTrue(woke.superseded.isNotEmpty())
        assertTrue(woke.superseded.all { it.nextAlertAt == null })
        // Re-alert 10 min later from the wake time.
        assertEquals(ms(12, 22, 40), repo.nextAlertAt())
    }

    @Test fun collectPersistsThroughTheRepositoryAndFlagsCatchUp() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        clock.instant = Instant.fromEpochMilliseconds(ms(12, 6, 3))
        val p = AlertPlan.collect(repo, policy)
        assertEquals(listOf(ms(12, 6)), p.slots.map { it.plannedAt })
        assertTrue(p.slots.single().catchUp, "3 min late = catch-up")
        assertEquals(ms(12, 6), p.slots.single().alertAt)
        assertEquals(ms(12, 6, 13), repo.nextAlertAt())
        // Nothing more is due right now.
        assertTrue(AlertPlan.collect(repo, policy).isEmpty)
    }

    @Test fun fourAlertCap() {
        var d = listOf(dose("a", 1_000_000))
        var now = 1_000_000L
        var rings = 0
        repeat(10) {
            val p = AlertPlan.plan(d, mapOf("a" to d), now, policy)
            rings += p.slots.size
            if (p.updates.isNotEmpty()) d = p.updates
            now = d.single().nextAlertAt ?: (now + 600_000)
        }
        assertEquals(4, rings)
        assertNull(d.single().nextAlertAt)
        assertEquals(4, d.single().alertCount)
    }

    @Test fun supersededSlotIsNeverRung() {
        val t = 10 * 3_600_000L
        val old = dose("a", t)
        val newer = dose("a", t + 8 * 3_600_000L)
        val now = newer.plannedAt + 60_000
        val p = AlertPlan.plan(listOf(old, newer), mapOf("a" to listOf(old, newer)), now, policy)
        assertEquals(listOf(newer.plannedAt), p.slots.map { it.plannedAt })
        assertEquals(listOf(old.id), p.superseded.map { it.id })
        assertTrue(AlertPlan.isSuperseded(listOf(old), mapOf("a" to listOf(old, newer)), now))
        assertTrue(AlertPlan.shouldClose(listOf(old), mapOf("a" to listOf(old, newer)), now))
    }

    @Test fun overdueSlotIsKept() {
        val t = 10 * 3_600_000L
        val late = dose("a", t)
        val next = dose("a", t + 8 * 3_600_000L)
        val now = t + 2 * 3_600_000L // two hours late, next dose not due yet: OVERDUE, still rings
        assertFalse(AlertPlan.isSuperseded(listOf(late), mapOf("a" to listOf(late, next)), now))
        assertFalse(AlertPlan.shouldClose(listOf(late), mapOf("a" to listOf(late, next)), now))
        val p = AlertPlan.plan(listOf(late), mapOf("a" to listOf(late, next)), now, policy)
        assertEquals(listOf(t), p.slots.map { it.plannedAt })
        assertTrue(p.slots.single().catchUp)
    }

    @Test fun mixedSlotKeepsTheDueDose() {
        val t = 10 * 3_600_000L
        val aOld = dose("a", t)
        val aNew = dose("a", t + 3_600_000L)
        val b = dose("b", t)
        val now = t + 3_600_000L + 1_000
        val byMed = mapOf("a" to listOf(aOld, aNew), "b" to listOf(b))
        assertFalse(AlertPlan.isSuperseded(listOf(aOld, b), byMed, now))
        val p = AlertPlan.plan(listOf(aOld, aNew, b), byMed, now, policy)
        assertEquals(listOf(b.id), p.slots.first { it.plannedAt == t }.doses.map { it.id })
        assertTrue(AlertPlan.shouldClose(emptyList(), byMed, now), "nothing pending = close")
    }

    @Test fun catchUpThreshold() {
        assertFalse(AlertPlan.isCatchUp(0, AlertPlan.CATCH_UP_AFTER_MS))
        assertTrue(AlertPlan.isCatchUp(0, AlertPlan.CATCH_UP_AFTER_MS + 1))
    }

    @Test fun nextWakeIgnoresHandledAndUsesPlannedTimeForFutureDoses() {
        val now = 5_000_000L
        val doses = listOf(
            dose("a", now - 1_000, alertAt = now + 600_000, count = 1), // snoozed / re-alert pending
            dose("b", now + 300_000, alertAt = null), // future, not armed yet: planned time
            dose("c", now - 50_000, status = DoseStatus.TAKEN),
            dose("d", now - 100_000, alertAt = null), // past, alerts exhausted
        )
        assertEquals(now + 300_000, AlertPlan.nextWakeAt(doses, now))
        assertNull(AlertPlan.nextWakeAt(listOf(doses[2], doses[3]), now))
    }
}
