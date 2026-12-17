package com.hazzatur.dosis.ui.today

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What moved out of the v0.4 TodayViewModel: classification, take-all, undo, back-fill, too-close, PRN guard. */
class TodayLogicTest {
    private val f = TodayFixture()
    private val vm = TodayViewModel(f.services)

    @AfterTest fun close() = f.services.db.close()

    private suspend fun status(id: String) = f.services.db.doses().byId(id)!!

    @Test fun superseded_dose_is_backfill_only_and_never_takeable() = runBlocking {
        f.seed()
        val ui = f.ui()
        assertTrue(ui.loaded)
        assertEquals(f.at(0, 0).let { dateOf(it, f.zone) }, ui.today)

        // 02:30 Testamol: the 08:30 one is already due, so it's NOT_LOGGED: back-fill only, never "take now".
        val missed = ui.notLogged.single()
        assertEquals(f.at(2, 30), missed.plannedAt)
        val item = missed.items.single()
        assertEquals("Testamol", item.med.name)
        assertEquals(DoseState.NOT_LOGGED, item.state)
        assertFalse(canActOn(item, f.now))

        // 08:30: both medicines due now, in name order; Take / Skip offered.
        val due = ui.dueNow.single()
        assertEquals(f.at(8, 30), due.plannedAt)
        assertEquals(listOf("Placebina", "Testamol"), due.items.map { it.med.name })
        assertTrue(due.items.all { it.state == DoseState.DUE && canActOn(it, f.now) })

        // Today: 02:30, 08:30, 14:30, 20:30. Next: tomorrow 02:30. Upcoming more than 1 h away: no Take.
        assertEquals(listOf(f.at(2, 30), f.at(8, 30), f.at(14, 30), f.at(20, 30)), ui.todaySlots.map { it.plannedAt })
        assertEquals(f.at(2, 30, day = 15), ui.nextSlot!!.plannedAt)
        val later = ui.todaySlots.first { it.plannedAt == f.at(14, 30) }.items.single()
        assertEquals(DoseState.UPCOMING, later.state)
        assertFalse(canActOn(later, f.now))
        assertTrue(canActOn(later, f.at(13, 45)))

        // As needed: only the PRN medicine, never a slot.
        assertEquals(listOf("Placebina gotas"), ui.prn.map { it.med.name })
        assertTrue(ui.prn.single().let { it.lastTakenAt == null && it.takenLast24h == 0 && it.nextAllowedAt == null })
        assertTrue(ui.todaySlots.flatMap { it.items }.none { it.med.id == f.gotas.id })
    }

    @Test fun overdue_never_becomes_missed_on_its_own() = runBlocking {
        f.seed()
        // 3.5 h later, nothing logged: 08:30 is late, 02:30 still only "not logged"; no row was rewritten.
        f.setNow(f.at(12, 0))
        val ui = f.ui()
        assertEquals(DoseState.OVERDUE, ui.dueNow.single().items.first().state)
        assertEquals(DoseState.NOT_LOGGED, ui.notLogged.single().items.single().state)
        assertTrue(f.services.db.doses().everything().all { it.status == DoseStatus.PLANNED })
    }

    @Test fun take_all_then_undo_restores_the_slot() = runBlocking {
        f.seed()
        val slot = f.ui().dueNow.single()
        val previous = vm.takeAllNow(slot)!! // v0.7: takeShown(card ids); null = refused (2+ people)
        assertEquals(setOf(f.testamolDue.id, f.placebinaDue.id), previous.map { it.id }.toSet())
        assertTrue(previous.all { it.status == DoseStatus.PLANNED })
        for (id in listOf(f.testamolDue.id, f.placebinaDue.id)) {
            val d = status(id)
            assertEquals(DoseStatus.TAKEN, d.status)
            assertEquals(f.now, d.actualAt)
        }
        // The back-fill dose of the same medication is untouched by "Take all".
        assertEquals(DoseStatus.PLANNED, status(f.testamolMissed.id).status)
        assertTrue(f.ui().dueNow.isEmpty())

        vm.undoNow(previous)
        for (id in listOf(f.testamolDue.id, f.placebinaDue.id)) {
            val d = status(id)
            assertEquals(DoseStatus.PLANNED, d.status)
            assertNull(d.actualAt)
            assertNull(d.amount)
        }
        assertEquals(2, f.ui().dueNow.single().items.size)
    }

    @Test fun row_undo_after_take_and_skip() = runBlocking {
        f.seed()
        val item = f.ui().dueNow.single().items.first { it.med.id == f.testamol.id }
        vm.takeNow(item)
        val taken = f.ui().dueNow.single().items.single() // only Placebina left due
        assertEquals("Placebina", taken.med.name)
        val row = f.ui().todaySlots.first { it.plannedAt == f.at(8, 30) }.items.first { it.med.id == f.testamol.id }
        assertEquals(DoseState.TAKEN, row.state)
        // TodayScreen's row undo: the logged row as PLANNED.
        vm.undoNow(listOf(row.dose.copy(status = DoseStatus.PLANNED, actualAt = null)))
        assertEquals(DoseStatus.PLANNED, status(f.testamolDue.id).status)

        vm.skipNow(item)
        assertEquals(DoseStatus.SKIPPED, status(f.testamolDue.id).status)
        vm.undoNow(listOf(item.dose))
        assertEquals(DoseStatus.PLANNED, status(f.testamolDue.id).status)
    }

    @Test fun backfill_all_on_time_not_taken_and_unsure() = runBlocking {
        f.seed()
        val slot = f.ui().notLogged.single()
        val prev = vm.allOnTimeNow(slot)
        assertEquals(listOf(f.testamolMissed.id), prev.map { it.id })
        val d = status(f.testamolMissed.id)
        assertEquals(DoseStatus.TAKEN, d.status)
        assertEquals(f.at(2, 30), d.actualAt)
        // The due dose is not touched by a back-fill.
        assertEquals(DoseStatus.PLANNED, status(f.testamolDue.id).status)
        assertTrue(f.ui().notLogged.isEmpty())

        vm.undoNow(prev)
        val item = f.ui().notLogged.single().items.single()
        vm.skipNow(item)
        assertEquals(DoseStatus.SKIPPED, status(item.dose.id).status)
        vm.unknownNow(item)
        assertEquals(DoseStatus.UNKNOWN, status(item.dose.id).status)
        assertNull(status(item.dose.id).actualAt)
    }

    @Test fun backfill_time_picks_the_planned_day_or_the_next_and_never_the_future() {
        val z = f.zone
        val planned = f.at(20, 30, day = 13)
        val now = f.at(9, 0)
        assertEquals(f.at(21, 10, day = 13), backfillTakenAt(planned, 21, 10, now, z))
        assertEquals(f.at(19, 0, day = 13), backfillTakenAt(planned, 19, 0, now, z)) // 1.5 h early: same day
        assertEquals(f.at(0, 40), backfillTakenAt(planned, 0, 40, now, z)) // > 2 h before planned: next day
        assertEquals(now, backfillTakenAt(f.at(8, 30), 18, 0, now, z)) // later than now: now
    }

    @Test fun too_close_warning_only_when_next_dose_is_near() = runBlocking {
        f.seed()
        // 09:00: next Testamol at 14:30, spacing 6 h → 5.5 h away: no warning.
        var item = f.ui().dueNow.single().items.first { it.med.id == f.testamol.id }
        assertNull(vm.tooCloseWarning(item))
        // 12:00, still not taken: next in 150 min < 3 h → warn with the minutes.
        f.setNow(f.at(12, 0))
        item = f.ui().dueNow.single().items.first { it.med.id == f.testamol.id }
        assertEquals(DoseState.OVERDUE, item.state)
        assertEquals(150L, vm.tooCloseWarning(item))
    }

    @Test fun prn_card_guard_min_interval_and_max_per_day() {
        val rule = ScheduleRule.AsNeeded(minIntervalMinutes = 240, maxPerDay = 3)
        val now = f.at(12, 0)
        // Nothing taken: no warning.
        assertNull(prnItem(f.gotas, rule, emptyList(), now).nextAllowedAt)
        // Taken 1 h ago: available 4 h after it.
        prnItem(f.gotas, rule, listOf(f.at(11, 0)), now).let {
            assertEquals(f.at(15, 0), it.nextAllowedAt)
            assertEquals(1, it.takenLast24h)
            assertEquals(f.at(11, 0), it.lastTakenAt)
        }
        // Taken 5 h ago: fine again.
        assertNull(prnItem(f.gotas, rule, listOf(f.at(7, 0)), now).nextAllowedAt)
        // 3 in 24 h (max): available when the oldest leaves the window, later than the min interval.
        prnItem(f.gotas, rule, listOf(f.at(13, 0, day = 13), f.at(20, 0, day = 13), f.at(6, 0)), now).let {
            assertEquals(3, it.takenLast24h)
            assertEquals(f.at(13, 0), it.nextAllowedAt)
        }
        // One of them older than 24 h: not counted.
        assertEquals(2, prnItem(f.gotas, rule, listOf(f.at(11, 0, day = 13), f.at(20, 0, day = 13), f.at(6, 0)), now).takenLast24h)
    }

    @Test fun prn_card_counts_logged_doses() = runBlocking {
        f.seed()
        f.services.repo.takeAsNeeded(f.gotas.id, f.at(8, 0))
        val p = f.ui().prn.single()
        assertEquals(1, p.takenLast24h)
        assertEquals(f.at(12, 0), p.nextAllowedAt)
        assertEquals(listOf("Placebina gotas"), f.ui().recent24h.map { it.med.name })
        // An as-needed row is never a slot.
        assertTrue(f.ui().todaySlots.none { s -> s.items.any { it.med.id == f.gotas.id } })
    }

    @Test fun quick_question_is_saved_as_an_open_question() = runBlocking {
        f.seed()
        assertTrue(vm.addQuestionNow("Testamol with food?"))
        val q = f.ui().questions.single()
        assertEquals(InstructionKind.QUESTION, q.kind)
        assertFalse(q.done)
        assertEquals(1, f.services.db.instructions().observeAll().first().size)
    }
}
