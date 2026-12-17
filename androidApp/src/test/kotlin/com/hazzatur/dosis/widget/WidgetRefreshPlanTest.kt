package com.hazzatur.dosis.widget

import com.hazzatur.dosis.widget.WidgetRefreshPlan.MIN_GAP_MS
import com.hazzatur.dosis.widget.WidgetRefreshPlan.Plan
import com.hazzatur.dosis.widget.WidgetRefreshPlan.SLACK_MS
import com.hazzatur.dosis.widget.WidgetRefreshPlan.WINDOW_MS
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The widget redraw alarm's timing rules (v0.8 item 4). */
class WidgetRefreshPlanTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun choose(at: Long?, canExact: Boolean = true, lastArmedAt: Long? = null, nextReminderAt: Long? = null) =
        WidgetRefreshPlan.choose(at, now, canExact, lastArmedAt, nextReminderAt)

    @Test fun nothingToExpireCancels() {
        assertEquals(Plan.Cancel, choose(null))
        assertEquals(Plan.Cancel, choose(null, lastArmedAt = now + 5 * min))
    }

    @Test fun exactWhenAllowedElseTenMinuteWindow() {
        assertEquals(Plan.Arm(now + 20 * min + SLACK_MS, exact = true), choose(now + 20 * min))
        val inexact = choose(now + 20 * min, canExact = false) as Plan.Arm
        assertEquals(now + 20 * min + SLACK_MS, inexact.atMs)
        assertFalse(inexact.exact)
        assertEquals(WINDOW_MS, inexact.windowMs)
        assertEquals(10 * min, WINDOW_MS)
        assertEquals(0L, (choose(now + 20 * min) as Plan.Arm).windowMs)
    }

    @Test fun pastDeadlineIsClampedToNow() {
        assertEquals(Plan.Arm(now + SLACK_MS, true), choose(now - 5 * min))
        assertEquals(Plan.Arm(now + SLACK_MS, true), choose(now))
    }

    @Test fun atMostOneDeliveryPerFifteenMinutes() {
        // The previous widget alarm went off 2 min ago: a deadline in 3 min waits until 15 min after it.
        assertEquals(Plan.Arm(now - 2 * min + MIN_GAP_MS, true), choose(now + 3 * min, lastArmedAt = now - 2 * min))
        // A deadline later than the gap is kept as is.
        assertEquals(Plan.Arm(now + 30 * min + SLACK_MS, true), choose(now + 30 * min, lastArmedAt = now - 2 * min))
        // Long ago: no effect.
        assertEquals(Plan.Arm(now + 3 * min + SLACK_MS, true), choose(now + 3 * min, lastArmedAt = now - 60 * min))
        assertEquals(15 * min, MIN_GAP_MS)
    }

    @Test fun aPendingAlarmIsReplacedBySoonerRealDeadline() {
        assertEquals(Plan.Arm(now + 2 * min + SLACK_MS, true), choose(now + 2 * min, lastArmedAt = now + 20 * min))
        // Later real deadline: replaces it too (replacing adds no delivery).
        assertEquals(Plan.Arm(now + 40 * min + SLACK_MS, true), choose(now + 40 * min, lastArmedAt = now + 20 * min))
    }

    @Test fun aPastDeadlineNeverMovesAPendingAlarmEarlier() {
        assertEquals(Plan.Arm(now + 20 * min, true), choose(now - min, lastArmedAt = now + 20 * min))
    }

    @Test fun neverInTheTenMinutesBeforeTheNextReminder() {
        val reminder = now + 30 * min
        assertEquals(Plan.Skip, choose(reminder - 5 * min, nextReminderAt = reminder))
        assertEquals(Plan.Skip, choose(reminder - 10 * min, nextReminderAt = reminder))
        assertEquals(Plan.Skip, choose(reminder - SLACK_MS, nextReminderAt = reminder))
        // Just outside the quiet window, before or after: armed.
        assertEquals(Plan.Arm(reminder - 11 * min + SLACK_MS, true), choose(reminder - 11 * min, nextReminderAt = reminder))
        assertEquals(Plan.Arm(reminder + min + SLACK_MS, true), choose(reminder + min, nextReminderAt = reminder))
        // The 15 min gap is applied before the quiet window check.
        assertEquals(Plan.Skip, choose(now + min, lastArmedAt = now - min, nextReminderAt = now + 20 * min))
        // Unknown or past reminder time: no effect.
        assertEquals(Plan.Arm(now + 5 * min + SLACK_MS, true), choose(now + 5 * min, nextReminderAt = null))
        assertEquals(Plan.Arm(now + 5 * min + SLACK_MS, true), choose(now + 5 * min, nextReminderAt = now - min))
    }

    @Test fun refreshWithinThirtySecondsIsIgnored() {
        assertFalse(WidgetRefreshPlan.tooSoon(null, now))
        assertTrue(WidgetRefreshPlan.tooSoon(now - 29_999, now))
        assertTrue(WidgetRefreshPlan.tooSoon(now, now))
        assertFalse(WidgetRefreshPlan.tooSoon(now - 30_000, now))
        // Clock went back: not "too soon".
        assertFalse(WidgetRefreshPlan.tooSoon(now + 5 * min, now))
    }

    @Test fun redrawWaitersCompleteOnlyForDataReadAfterTheyAsked() {
        val before = WidgetRedraw.pending()
        val a = WidgetRedraw.expect(now)
        val b = WidgetRedraw.expect(now + 10)
        WidgetRedraw.drawn(now - 1) // data read before anyone asked: nobody completes
        assertFalse(a.isCompleted)
        assertFalse(b.isCompleted)
        WidgetRedraw.drawn(now + 5)
        assertTrue(a.isCompleted)
        assertFalse(b.isCompleted)
        WidgetRedraw.forget(b)
        assertEquals(before, WidgetRedraw.pending())
        WidgetRedraw.drawn(now + 100)
        assertFalse(b.isCompleted)
    }
}
