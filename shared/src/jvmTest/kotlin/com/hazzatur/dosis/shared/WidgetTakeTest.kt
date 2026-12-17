package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.shared.summary.WidgetTake
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Synthetic medicines only ("Testamol", "Placebina"). Times are local Mexico City, December 2026. */
class WidgetTakeTest {
    private val hour = 60 * 60_000L

    private fun med(id: String, name: String, stoppedAt: Long? = null, deleted: Boolean = false) = MedicationEntity(
        id = id, name = name, strength = "10 mg", doseAmount = 1.0, doseUnit = "tablet", scheduleJson = "{}",
        stoppedAt = stoppedAt, createdAt = 0, updatedAt = 0, updatedBy = "t", deleted = deleted,
    )

    private fun dose(medId: String, at: Long, status: DoseStatus = DoseStatus.PLANNED, deleted: Boolean = false) =
        DoseEntity(id = DoseEntity.idFor(medId, at), medicationId = medId, plannedAt = at, status = status, updatedAt = 0, updatedBy = "t", deleted = deleted)

    private fun prn(medId: String, at: Long) = DoseEntity(
        id = DoseLogic.asNeededId(medId, "u$at"), medicationId = medId, plannedAt = at, status = DoseStatus.TAKEN,
        actualAt = at, updatedAt = 0, updatedBy = "t",
    )

    private val a = med("a", "Testamol")
    private val b = med("b", "Placebina")

    /**
     * What the widget does: the summary from its window (last 2 days + next day + the next 64 PLANNED doses of any
     * medicine), the full dose list of each due medicine, and the slot's pending doses from the whole table.
     */
    private fun offerFor(
        all: List<DoseEntity>,
        meds: List<MedicationEntity>,
        now: Long,
        takeOn: Boolean = true,
        lockOn: Boolean = false,
    ): WidgetTake.Offer? {
        val live = all.filterNot { it.deleted }
        val window = live.filter { it.plannedAt >= now - 48 * hour && it.plannedAt < now + 24 * hour } +
            live.filter { it.status == DoseStatus.PLANNED && it.plannedAt >= now }.sortedBy { it.plannedAt }.take(64)
        val slot = NextSlot.of(window, meds, now)
        val sameMed = slot.items.map { it.medicationId }.distinct().associateWith { id -> live.filter { it.medicationId == id } }
        val pending = slot.atMs?.let { at -> live.filter { it.status == DoseStatus.PLANNED && it.plannedAt == at } }.orEmpty()
        val nextAny = live.filter { it.status == DoseStatus.PLANNED && it.plannedAt > now && !DoseLogic.isAsNeeded(it) }.minOfOrNull { it.plannedAt }
        return WidgetTake.offer(slot, sameMed, pending, meds, takeOn, lockOn, now, nextAny)
    }

    @Test fun oneSlotOneMedicineIsOffered() {
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        val o = assertNotNull(offerFor(doses, listOf(a), ms(13, 8, 5)))
        assertEquals(ms(13, 8), o.plannedAt)
        assertEquals(listOf(DoseEntity.idFor("a", ms(13, 8))), o.ids)
        assertEquals(1, o.count)
        // Never trusted for more than 2 h.
        assertEquals(ms(13, 10, 5), o.validUntil)
        // The too-close warning starts halfway to the next dose (14:00): the offer must be recomputed by then.
        assertEquals(ms(13, 14), assertNotNull(offerFor(doses, listOf(a), ms(13, 13))).validUntil)
    }

    @Test fun oneSlotTwoMedicinesIsOneTakeAll() {
        val doses = listOf(dose("a", ms(13, 8)), dose("b", ms(13, 8)), dose("a", ms(13, 20)), dose("b", ms(14, 8)))
        val o = assertNotNull(offerFor(doses, listOf(a, b), ms(13, 9)))
        assertEquals(2, o.count)
        assertEquals(listOf(DoseEntity.idFor("a", ms(13, 8)), DoseEntity.idFor("b", ms(13, 8))).sorted(), o.ids)
        // OVERDUE (more than an hour late) is still offered.
        assertNotNull(offerFor(doses, listOf(a, b), ms(13, 10, 30)))
    }

    @Test fun nextDoseIdsAreTheRowIds() {
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        val s = NextSlot.of(doses, listOf(a), ms(13, 9))
        assertEquals(listOf(DoseEntity.idFor("a", ms(13, 8))), s.items.map { it.doseId })
    }

    @Test fun twoSlotsAreNotOffered() {
        // A due since 08:00, B due since 09:00: two slots → open the app.
        val doses = listOf(dose("a", ms(13, 8)), dose("b", ms(13, 9)), dose("a", ms(13, 20)), dose("b", ms(13, 21)))
        assertNull(offerFor(doses, listOf(a, b), ms(13, 9, 5)))
    }

    @Test fun notLoggedOrSupersededInTheLast24hHidesTake() {
        // A's 20:00 yesterday was never logged and is superseded by today's 08:00.
        val doses = listOf(dose("a", ms(12, 20)), dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        assertNull(offerFor(doses, listOf(a), ms(13, 8, 5)))
        // Once it is back-filled, Take comes back.
        val backFilled = listOf(dose("a", ms(12, 20), DoseStatus.TAKEN), dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        assertNotNull(offerFor(backFilled, listOf(a), ms(13, 8, 5)))
        // Another medicine's superseded dose also hides it.
        val other = listOf(dose("b", ms(13, 0)), dose("b", ms(13, 4), DoseStatus.TAKEN), dose("b", ms(13, 16)),
            dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        assertNull(offerFor(other, listOf(a, b), ms(13, 8, 5)))
    }

    @Test fun supersededDoseIsNeverOfferedAsTakeNow() {
        // Only the superseded 08:00 and the due 14:00 of A: Take would only ever be for 14:00, and the attention count
        // hides it anyway.
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 14)), dose("a", ms(13, 20)))
        assertNull(offerFor(doses, listOf(a), ms(13, 14, 5)))
    }

    @Test fun tooCloseToTheNextDoseIsNotOffered() {
        // Every 12 h: 08:00 taken at 15:00 would be 5 h before 20:00 (less than half the spacing).
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        assertNull(offerFor(doses, listOf(a), ms(13, 15)))
        assertNotNull(offerFor(doses, listOf(a), ms(13, 13, 59)))
        // At exactly the warning start the offer is already gone (validUntil is exclusive).
        assertNull(offerFor(doses, listOf(a), ms(13, 14)))
    }

    @Test fun every72hMedicine40hLateWith64OtherUpcomingDosesIsNotOffered() {
        // Placebina every 72 h: due 40 h ago, next in 32 h (less than half of 72 h) → too close. Testamol rings every
        // 15 min, so the widget window's "next 64 upcoming" never reaches Placebina's next dose (redteam M1).
        val now = ms(14, 12)
        val p72 = listOf(dose("b", now - 40 * hour), dose("b", now + 32 * hour))
        val busy = (0 until 200).map { i -> dose("a", now + (i + 1) * 15 * 60_000L) } +
            (1..4).map { i -> dose("a", now - 40 * hour - i * 15 * 60_000L, DoseStatus.TAKEN) }
        val all = p72 + busy
        // The window alone would miss it: NextSlot sees Placebina as plainly due.
        val window = all.filter { it.plannedAt >= now - 48 * hour && it.plannedAt < now + 24 * hour } +
            all.filter { it.status == DoseStatus.PLANNED && it.plannedAt >= now }.sortedBy { it.plannedAt }.take(64)
        assertEquals(false, window.any { it.id == DoseEntity.idFor("b", now + 32 * hour) })
        assertEquals(NextSlot.State.DUE_NOW, NextSlot.of(window, listOf(a, b), now).state)
        // With the full list of the due medicine: no Take.
        assertNull(offerFor(all, listOf(a, b), now))
        // Sanity: the same medicine only 10 h late would be offered.
        val early = listOf(dose("b", now - 10 * hour), dose("b", now + 62 * hour)) + busy
        assertNotNull(offerFor(early, listOf(a, b), now))
    }

    @Test fun asNeededIsNeverOffered() {
        val p = med("p", "Testamol PRN")
        // Only a PRN log: nothing due.
        assertNull(offerFor(listOf(prn("p", ms(13, 7))), listOf(p), ms(13, 8)))
        // A PRN log next to a due scheduled dose doesn't change the offer (and is never part of it).
        val o = assertNotNull(offerFor(listOf(prn("p", ms(13, 8)), dose("a", ms(13, 8)), dose("a", ms(13, 20))), listOf(a, p), ms(13, 8, 5)))
        assertEquals(listOf(DoseEntity.idFor("a", ms(13, 8))), o.ids)
    }

    @Test fun appLockAndSwitchOffHideTake() {
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        assertNull(offerFor(doses, listOf(a), ms(13, 8, 5), lockOn = true))
        assertNull(offerFor(doses, listOf(a), ms(13, 8, 5), takeOn = false))
    }

    @Test fun stoppedCourseIsNotOffered() {
        // Stopped at 08:30: its 08:00 dose (before the stop) is still due, but Take goes through the app.
        val stopped = med("a", "Testamol", stoppedAt = ms(13, 8, 30))
        val doses = listOf(dose("a", ms(13, 8)))
        assertEquals(NextSlot.State.DUE_NOW, NextSlot.of(doses, listOf(stopped), ms(13, 9)).state)
        assertNull(offerFor(doses, listOf(stopped), ms(13, 9)))
    }

    @Test fun idsMismatchIsNotOffered() {
        val doses = listOf(dose("a", ms(13, 8)), dose("b", ms(13, 8)), dose("a", ms(13, 20)), dose("b", ms(13, 20)))
        val now = ms(13, 8, 5)
        val slot = NextSlot.of(doses, listOf(a, b), now)
        val sameMed = mapOf("a" to doses.filter { it.medicationId == "a" }, "b" to doses.filter { it.medicationId == "b" })
        val pending = doses.filter { it.plannedAt == ms(13, 8) }
        assertNotNull(WidgetTake.offer(slot, sameMed, pending, listOf(a, b), true, false, now))
        // A third pending dose in the slot (a medicine the summary didn't count, e.g. a deleted one): no Take.
        val extra = pending + dose("x", ms(13, 8))
        assertNull(WidgetTake.offer(slot, sameMed, extra, listOf(a, b), true, false, now))
        // One of the due doses no longer pending (logged meanwhile): no Take.
        assertNull(WidgetTake.offer(slot, sameMed, pending.take(1), listOf(a, b), true, false, now))
        // A due medicine's full list is missing: fail closed.
        assertNull(WidgetTake.offer(slot, mapOf("a" to sameMed.getValue("a")), pending, listOf(a, b), true, false, now))
        // The full list says the dose was taken meanwhile: no Take.
        val takenA = sameMed + ("a" to listOf(dose("a", ms(13, 8), DoseStatus.TAKEN), dose("a", ms(13, 20))))
        assertNull(WidgetTake.offer(slot, takenA, pending, listOf(a, b), true, false, now))
    }

    @Test fun deletedMedicineAndNoDataAreNotOffered() {
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(13, 20)))
        val now = ms(13, 8, 5)
        val slot = NextSlot.of(doses, listOf(a), now)
        val sameMed = mapOf("a" to doses)
        val pending = doses.take(1)
        assertNull(WidgetTake.offer(slot, sameMed, pending, listOf(med("a", "Testamol", deleted = true)), true, false, now))
        assertNull(WidgetTake.offer(slot, sameMed, pending, emptyList(), true, false, now))
        assertNull(WidgetTake.offer(null, sameMed, pending, listOf(a), true, false, now))
        // Upcoming slots never get Take.
        assertNull(offerFor(doses, listOf(a), ms(13, 7)))
    }

    @Test fun validUntilIsTheEarliestOfWarningNextDoseAnyNextDoseAndTwoHours() {
        // Every 24 h: warning starts 12 h after the dose; another medicine's dose at 08:30 comes first.
        val doses = listOf(dose("a", ms(13, 8)), dose("a", ms(14, 8)), dose("b", ms(13, 8, 30)), dose("b", ms(13, 20, 30)))
        val o = assertNotNull(offerFor(doses, listOf(a, b), ms(13, 8, 5)))
        assertEquals(ms(13, 8, 30), o.validUntil)
        // Without it: capped at now + 2 h.
        val solo = listOf(dose("a", ms(13, 8)), dose("a", ms(14, 8)))
        assertEquals(ms(13, 10, 5), assertNotNull(offerFor(solo, listOf(a), ms(13, 8, 5))).validUntil)
        // Last dose of a course (no next dose): capped at now + 2 h.
        assertEquals(ms(13, 10, 5), assertNotNull(offerFor(listOf(dose("a", ms(13, 8))), listOf(a), ms(13, 8, 5))).validUntil)
    }
}
