package com.hazzatur.dosis.widget

/**
 * When to post the widget's own redraw alarm ([WidgetRefreshAlarm]). Pure, so the rules are unit-tested.
 *
 * Rules (v0.8 plan §1 "Widget", advice-platform 1–9, redteam H3):
 * - nothing expires → cancel;
 * - fire 1 s after the deadline (the same slack as [WidgetRefreshWorker]); a past deadline is clamped to now;
 * - at most one widget alarm delivery per [MIN_GAP_MS]: after the previous widget alarm went off, the next one is
 *   pushed to at least 15 min after it. While one is still pending, a new real (future) deadline replaces it,
 *   earlier or later: replacing adds no delivery. A past deadline never moves a pending one;
 * - never in the [REMINDER_QUIET_MS] before the next reminder: the reminder's own reconcile redraws the widget then,
 *   and the widget must not use up the app's alarm quota right before a reminder (→ [Plan.Skip], which cancels);
 * - exact when the app may schedule exact alarms, else a [WINDOW_MS] window.
 */
internal object WidgetRefreshPlan {
    const val SLACK_MS = 1_000L
    const val WINDOW_MS = 10 * 60_000L
    const val MIN_GAP_MS = 15 * 60_000L
    const val REMINDER_QUIET_MS = 10 * 60_000L

    sealed interface Plan {
        /** Nothing to expire: cancel any armed widget alarm. */
        data object Cancel : Plan

        /** Too close before the next reminder: cancel any armed widget alarm; the reminder redraws the widget. */
        data object Skip : Plan

        /** Post the alarm for [atMs]; [exact] false = a [WINDOW_MS] window starting at [atMs]. */
        data class Arm(val atMs: Long, val exact: Boolean) : Plan {
            val windowMs: Long get() = if (exact) 0L else WINDOW_MS
        }
    }

    /**
     * [atMs]: the widget's next deadline ([WidgetLayout.nextRefreshAt]); [lastArmedAt]: the trigger time of the last
     * widget alarm posted (pending if after [now], gone off or cancelled otherwise; null = none known);
     * [nextReminderAt]: the next reminder alarm, null = unknown.
     */
    fun choose(atMs: Long?, now: Long, canExact: Boolean, lastArmedAt: Long?, nextReminderAt: Long? = null): Plan {
        if (atMs == null) return Plan.Cancel
        val real = atMs > now
        var at = maxOf(atMs, now) + SLACK_MS
        if (lastArmedAt != null) {
            at = if (lastArmedAt > now) {
                if (real) at else maxOf(at, lastArmedAt)
            } else {
                maxOf(at, lastArmedAt + MIN_GAP_MS)
            }
        }
        if (nextReminderAt != null && at in (nextReminderAt - REMINDER_QUIET_MS)..nextReminderAt) return Plan.Skip
        return Plan.Arm(at, canExact)
    }

    /** RT L1: the receiver is exported, so anyone can send REFRESH: ignore one within [MIN_REDRAW_GAP_MS] of the last. */
    const val MIN_REDRAW_GAP_MS = 30_000L

    fun tooSoon(lastRedrawAt: Long?, now: Long): Boolean = lastRedrawAt != null && now - lastRedrawAt in 0 until MIN_REDRAW_GAP_MS
}
