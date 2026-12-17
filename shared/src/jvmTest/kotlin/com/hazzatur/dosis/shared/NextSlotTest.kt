package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.shared.summary.NextSlot.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Synthetic medicines only. Times are local Mexico City (UTC-6, no DST), December 2026. */
class NextSlotTest {
    private fun med(id: String, name: String = id, stoppedAt: Long? = null, deleted: Boolean = false, amount: Double = 1.0) =
        MedicationEntity(
            id = id, name = name, strength = "10 mg", doseAmount = amount, doseUnit = "tablet", scheduleJson = "{}",
            stoppedAt = stoppedAt, createdAt = 0, updatedAt = 0, updatedBy = "t", deleted = deleted,
        )

    private fun dose(medId: String, at: Long, status: DoseStatus = DoseStatus.PLANNED, deleted: Boolean = false) =
        DoseEntity(id = DoseEntity.idFor(medId, at), medicationId = medId, plannedAt = at, status = status, updatedAt = 0, updatedBy = "t", deleted = deleted)

    private fun prn(medId: String, at: Long) = DoseEntity(
        id = DoseLogic.asNeededId(medId, "u$at"), medicationId = medId, plannedAt = at, status = DoseStatus.TAKEN,
        actualAt = at, updatedAt = 0, updatedBy = "t",
    )

    private val a = med("a", "Med A")
    private val b = med("b", "Med B")
    private val p = med("p", "Med PRN")

    @Test fun nothingScheduledIsNone() {
        val s = NextSlot.of(emptyList(), listOf(a), ms(13, 9))
        assertEquals(State.NONE, s.state)
        assertNull(s.atMs)
        assertEquals(0, s.needsAttentionCount)
        // Only logged history left: still NONE.
        val s2 = NextSlot.of(listOf(dose("a", ms(13, 8), DoseStatus.TAKEN)), listOf(a), ms(13, 9))
        assertEquals(State.NONE, s2.state)
    }

    @Test fun upcomingSlotGroupsItsMedicines() {
        val doses = listOf(dose("a", ms(13, 20)), dose("b", ms(13, 20)), dose("a", ms(14, 8)), dose("b", ms(13, 22)))
        val s = NextSlot.of(doses, listOf(b, a), ms(13, 12))
        assertEquals(State.UPCOMING, s.state)
        assertEquals(ms(13, 20), s.atMs)
        assertEquals(listOf("Med A", "Med B"), s.items.map { it.name })
        assertEquals(1.0, s.items.first().amount)
        assertEquals("tablet", s.items.first().unit)
    }

    @Test fun asNeededIsIgnored() {
        // A PRN log (even one "planned" in the future by a skewed clock) never becomes the next slot.
        val doses = listOf(prn("p", ms(13, 11)), prn("p", ms(13, 13)), dose("a", ms(13, 20)))
        val s = NextSlot.of(doses, listOf(a, p), ms(13, 12))
        assertEquals(State.UPCOMING, s.state)
        assertEquals(ms(13, 20), s.atMs)
        assertEquals(listOf("a"), s.items.map { it.medicationId })
        // Only PRN medicines: nothing scheduled.
        assertEquals(State.NONE, NextSlot.of(listOf(prn("p", ms(13, 11))), listOf(p), ms(13, 12)).state)
    }

    @Test fun stoppedDeletedAndTombstonedAreIgnored() {
        val stopped = med("s", "Med S", stoppedAt = ms(13, 10))
        val gone = med("g", "Med G", deleted = true)
        val doses = listOf(
            dose("s", ms(13, 14)), dose("g", ms(13, 14)), dose("a", ms(13, 14), deleted = true),
            dose("a", ms(13, 20)),
        )
        val s = NextSlot.of(doses, listOf(a, stopped, gone), ms(13, 12))
        assertEquals(ms(13, 20), s.atMs)
        assertEquals(listOf("a"), s.items.map { it.medicationId })
    }

    @Test fun overdueSlotIsDueNow() {
        // 08:00 not logged at 10:30 (OVERDUE, next dose of A is at 20:00): due now.
        val doses = listOf(dose("a", ms(13, 8)), dose("b", ms(13, 8)), dose("a", ms(13, 20)), dose("b", ms(13, 20)))
        val s = NextSlot.of(doses, listOf(a, b), ms(13, 10, 30))
        assertEquals(State.DUE_NOW, s.state)
        assertEquals(ms(13, 8), s.atMs)
        assertEquals(2, s.items.size)
        assertEquals(0, s.needsAttentionCount)
        // Just due (5 min) is due now too.
        assertEquals(State.DUE_NOW, NextSlot.of(doses, listOf(a, b), ms(13, 8, 5)).state)
    }

    @Test fun loggedSlotMovesToNext() {
        val doses = listOf(
            dose("a", ms(13, 8), DoseStatus.TAKEN), dose("b", ms(13, 8), DoseStatus.SKIPPED),
            dose("a", ms(13, 20)), dose("b", ms(13, 20)),
        )
        val s = NextSlot.of(doses, listOf(a, b), ms(13, 8, 5))
        assertEquals(State.UPCOMING, s.state)
        assertEquals(ms(13, 20), s.atMs)
        // Half logged: only the remaining medicine is due.
        val half = doses.toMutableList().apply { set(1, dose("b", ms(13, 8))) }
        val h = NextSlot.of(half, listOf(a, b), ms(13, 8, 5))
        assertEquals(State.DUE_NOW, h.state)
        assertEquals(listOf("b"), h.items.map { it.medicationId })
    }

    @Test fun needsAttentionCountsSupersededDosesInTheLast24h() {
        val doses = listOf(
            dose("a", ms(12, 6)), // superseded, but more than 24 h before now: not counted
            dose("a", ms(12, 20)), // superseded, within 24 h: counted
            dose("b", ms(13, 0)), // superseded: counted
            dose("b", ms(13, 4), DoseStatus.UNKNOWN), // logged ("not sure"): not counted
            dose("a", ms(13, 8)), dose("b", ms(13, 8)), // due now
            dose("a", ms(13, 20)),
        )
        val s = NextSlot.of(doses, listOf(a, b), ms(13, 9))
        assertEquals(State.DUE_NOW, s.state)
        assertEquals(ms(13, 8), s.atMs)
        assertEquals(2, s.needsAttentionCount)
    }

    @Test fun needsAttentionWithNothingDue() {
        // A's 08:00 dose was never logged, and A's 14:00 dose was skipped: 08:00 is superseded, nothing is due.
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 14), DoseStatus.SKIPPED), dose("a", ms(13, 20)))
        val s = NextSlot.of(doses, listOf(a), ms(13, 15))
        assertEquals(State.UPCOMING, s.state)
        assertEquals(ms(13, 20), s.atMs)
        assertEquals(1, s.needsAttentionCount)
    }

    @Test fun dayBoundariesInMexicoCity() {
        // 23:30 → next dose 00:30 tomorrow.
        val doses = listOf(dose("a", ms(13, 23, 50), DoseStatus.TAKEN), dose("a", ms(14, 0, 30)), dose("a", ms(14, 12, 30)))
        val s = NextSlot.of(doses, listOf(a), ms(13, 23, 55))
        assertEquals(State.UPCOMING, s.state)
        assertEquals(ms(14, 0, 30), s.atMs)
        assertEquals(1, NextSlot.daysFromToday(s.atMs!!, ms(13, 23, 55), MX))
        assertEquals(0, NextSlot.daysFromToday(s.atMs!!, ms(14, 0, 1), MX))
        // 23:59 local is still "today" even though it is already the next day in UTC.
        assertEquals(0, NextSlot.daysFromToday(ms(13, 23, 59), ms(13, 18), MX))
        assertEquals(-1, NextSlot.daysFromToday(ms(12, 23, 59), ms(13, 0, 0), MX))
        // A dose from 23:50 yesterday still unlogged after midnight is due now (the next one is at 12:30).
        val late = listOf(dose("a", ms(13, 23, 50)), dose("a", ms(14, 12, 30)))
        val d = NextSlot.of(late, listOf(a), ms(14, 0, 20))
        assertEquals(State.DUE_NOW, d.state)
        assertEquals(-1, NextSlot.daysFromToday(d.atMs!!, ms(14, 0, 20), MX))
    }
}
