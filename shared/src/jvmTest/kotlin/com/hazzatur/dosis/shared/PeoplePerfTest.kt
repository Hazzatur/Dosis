package com.hazzatur.dosis.shared

import androidx.room3.withWriteTransaction
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.shared.summary.WidgetTake
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * Plan §11 G0 / AP §6: 4 people × 6 medicines × 4 doses a day × 2 years of history (+ a 30-day horizon), with all 24
 * medicines due at the same 08:00. Budgets (generous on purpose; timings are printed, numbers only):
 * `collectDueAlerts` < 1 s, 10 × `alertPendingInSlot` < 100 ms, NextSlot + WidgetTake < 200 ms.
 */
class PeoplePerfTest {
    private val db = memoryDb()
    private val now = ms(14, 8, 0) + 10_000
    private val clock = MutableClock(kotlin.time.Instant.fromEpochMilliseconds(now))
    private val people = listOf(People.UNO, People.DOS, People.NINO, PersonEntity.DEFAULT_ID)
    private val scope = RingScope(connectedFresh = true, master = true, muted = setOf(People.DOS), livePeople = people.toSet())
    private val repo = DosisRepository(db, "phone", clock, ringScope = { scope })
    private val day = 86_400_000L

    @AfterTest fun close() = db.close()

    private val schedule = """{"rule":{"type":"times","startDate":"2024-12-14","times":["08:00","12:00","16:00","20:00"]},"end":{"type":"never"},"zoneId":"America/Mexico_City"}"""

    private suspend fun seed(): List<MedicationEntity> {
        repo.seedPeople(People.UNO, People.DOS, People.NINO)
        val meds = people.flatMap { p -> (1..6).map { i -> MedicationEntity(id = "$p-m$i", name = "Med $i", scheduleJson = schedule, createdAt = 1, updatedAt = 1, updatedBy = "x", dirty = false, personId = p) } }
        db.medications().upsert(*meds.toTypedArray())
        val eight = ms(14, 8)
        val offsets = listOf(0L, 4 * 3_600_000L, 8 * 3_600_000L, 12 * 3_600_000L)
        db.withWriteTransaction {
            for (m in meds) {
                val rows = ArrayList<DoseEntity>(3_100)
                for (d in -730..30) for (o in offsets) {
                    val at = eight + d * day + o
                    rows += if (at < eight) {
                        DoseEntity(DoseEntity.idFor(m.id, at), m.id, at, DoseStatus.TAKEN, actualAt = at + 60_000, updatedAt = at, updatedBy = "x", dirty = false, amount = 1.0, amountUnit = "tablet")
                    } else {
                        DoseEntity(DoseEntity.idFor(m.id, at), m.id, at, DoseStatus.PLANNED, nextAlertAt = at, updatedAt = 0, updatedBy = "", dirty = false)
                    }
                }
                db.doses().upsertAll(rows)
            }
        }
        return meds
    }

    private inline fun <T> timed(label: String, block: () -> T): Pair<T, Long> {
        val mark = TimeSource.Monotonic.markNow()
        val r = block()
        val ms = mark.elapsedNow().inWholeMilliseconds
        println("PeoplePerf $label: $ms ms")
        return r to ms
    }

    @Test fun fourPeopleTwoYears() = runTest {
        seed()
        assertTrue(db.doses().everything().size > 70_000)
        repo.hlc.warmUp()
        val slot = ms(14, 8)

        val (due, collectMs) = timed("collectDueAlerts") { repo.collectDueAlertsScoped() }
        assertEquals(18, due.inScope.getValue(slot).size)
        assertEquals(6, due.outOfScope.getValue(slot).size)
        assertTrue(collectMs < 1_000, "collectDueAlerts took $collectMs ms")

        val (pending, pendingMs) = timed("10x alertPendingInSlot") { var p = emptyList<DoseEntity>(); repeat(10) { p = repo.alertPendingInSlot(slot) }; p }
        assertEquals(18, pending.size)
        assertTrue(pendingMs < 100, "10x alertPendingInSlot took $pendingMs ms")

        // The widget path (W): scoped medicines before NextSlot.of, then the single-person Take offer.
        val (offer, widgetMs) = timed("NextSlot+WidgetTake") {
            val doses = db.doses().range(now - 2 * day, now + day) + db.doses().upcoming(now, 64)
            val meds = db.medications().all().filter { scope.ringsFor(it) && it.personId == People.UNO }
            val next = NextSlot.of(doses, meds, now)
            val at = assertNotNull(next.atMs)
            val sameMed = next.items.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
            val nextAny = doses.filter { !it.deleted && it.status == DoseStatus.PLANNED && !DoseLogic.isAsNeeded(it) && it.plannedAt > now }.minOfOrNull { it.plannedAt }
            val slotPending = repo.alertPendingInSlot(at).filter { p -> meds.any { it.id == p.medicationId } }
            WidgetTake.offer(next, sameMed, slotPending, meds, takeButtonOn = true, appLockOn = false, nowMs = now, nextAnyAt = nextAny)
        }
        assertEquals(6, assertNotNull(offer).count)
        assertTrue(widgetMs < 200, "NextSlot+WidgetTake took $widgetMs ms")
    }
}
