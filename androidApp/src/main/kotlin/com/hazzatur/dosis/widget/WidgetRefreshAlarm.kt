package com.hazzatur.dosis.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.hazzatur.dosis.graph
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * v0.8 (item 4): redraws the widget when what it shows expires ("Logged at", "Not logged", a Take offer's
 * `validUntil`) with a plain, non-waking [AlarmManager.RTC] alarm to [DosisWidgetReceiver], because the delayed
 * [WidgetRefreshWorker] (kept as a fallback) can run late on newer Android versions.
 *
 * - Only `setExact(RTC)` (when exact alarms are allowed) or `setWindow(RTC, 10 min)`, and `cancel`. Never a waking
 *   type and never a Doze-exempt call: those share the per-app quota with the reminders. With the screen off the
 *   alarm waits for the next wake, when someone can see the widget anyway.
 * - At most one widget alarm: one PendingIntent (explicit component, fixed action, request code 0, no data, no
 *   extras), so posting again replaces it. Timing rules: [WidgetRefreshPlan].
 * - The receiver treats REFRESH as untrusted (the receiver is exported): it reads nothing from the intent, logs
 *   nothing, ignores one within 30 s of the last, and only bumps the widget's ticks and waits (≤ 8 s) for the redraw.
 * Never throws.
 */
internal object WidgetRefreshAlarm {
    const val ACTION_REFRESH = "com.hazzatur.dosis.widget.REFRESH"
    const val REDRAW_TIMEOUT_MS = 8_000L

    private const val FILE = "widget_refresh"
    /** Trigger time of the last widget alarm posted (survives the process for the 15 min gap). */
    private const val ARMED_AT = "armed_at"

    /** The deadline the current plan was made for (dedupe: [WidgetData.load] runs on every redraw). */
    private var requestedFor: Long? = null

    @Volatile private var lastRedrawAt: Long? = null

    private fun intent(context: Context): Intent =
        Intent(context, DosisWidgetReceiver::class.java).setAction(ACTION_REFRESH)

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Plan the redraw for [atMs] (null = nothing expires). Never throws. */
    @Synchronized
    fun scheduleAt(context: Context, atMs: Long?) {
        if (atMs == requestedFor) return
        try {
            val app = context.applicationContext
            val am = app.getSystemService(AlarmManager::class.java) ?: return
            val now = System.currentTimeMillis()
            val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            val p = prefs(app)
            val lastArmedAt = if (p.contains(ARMED_AT)) p.getLong(ARMED_AT, 0) else null
            // Read-only: the reminder scheduler's last armed time (null in a fresh process until it reconciles).
            val nextReminderAt = runCatching { app.graph.scheduler.nextAt }.getOrNull()
            when (val plan = WidgetRefreshPlan.choose(atMs, now, canExact, lastArmedAt, nextReminderAt)) {
                WidgetRefreshPlan.Plan.Cancel, WidgetRefreshPlan.Plan.Skip -> cancelAlarm(app, am)
                is WidgetRefreshPlan.Plan.Arm -> {
                    post(app, am, plan)
                    p.edit { putLong(ARMED_AT, plan.atMs) }
                }
            }
            requestedFor = atMs
        } catch (_: Throwable) {
            // No widget alarm: the fallback worker and the next reminder reconcile still redraw the widget.
        }
    }

    private fun post(context: Context, am: AlarmManager, plan: WidgetRefreshPlan.Plan.Arm) {
        val pi = PendingIntent.getBroadcast(
            context, 0, intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (plan.exact) {
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                    am.setExact(AlarmManager.RTC, plan.atMs, pi)
                    return
                }
            } catch (_: SecurityException) {
                // The exact-alarm permission went away between the check and the call: fall back to a window.
            }
        }
        am.setWindow(AlarmManager.RTC, plan.atMs, WidgetRefreshPlan.WINDOW_MS, pi)
    }

    private fun cancelAlarm(context: Context, am: AlarmManager) {
        val pi = PendingIntent.getBroadcast(
            context, 0, intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) ?: return
        am.cancel(pi)
        pi.cancel()
    }

    /** The last widget is gone: no alarm should start the app for it. Never throws. */
    @Synchronized
    fun cancel(context: Context) {
        try {
            val app = context.applicationContext
            app.getSystemService(AlarmManager::class.java)?.let { cancelAlarm(app, it) }
        } catch (_: Throwable) {
            // Nothing armed, or nothing we can do: a stray REFRESH only redraws.
        }
        requestedFor = null
    }

    /**
     * The REFRESH broadcast arrived (from our alarm, or from anyone: it is not trusted). Bumps the widget's ticks so a
     * live session recomposes (or Glance starts one), then waits until a composition shows data read after now, at
     * most [REDRAW_TIMEOUT_MS], so the process stays in receiver state until the widget is redrawn. Never throws.
     */
    suspend fun onRefresh(context: Context) {
        try {
            val now = System.currentTimeMillis()
            if (WidgetRefreshPlan.tooSoon(lastRedrawAt, now)) return
            lastRedrawAt = now
            val app = context.applicationContext
            synchronized(this) { requestedFor = null } // the deadline it fired for has passed: plan the next one
            if (GlanceAppWidgetManager(app).getGlanceIds(DosisWidget::class.java).isEmpty()) {
                cancel(app)
                return
            }
            val drawn = WidgetRedraw.expect(now)
            try {
                WidgetUpdater.refreshAllNow(app)
                withTimeoutOrNull(REDRAW_TIMEOUT_MS) { drawn.await() }
            } finally {
                WidgetRedraw.forget(drawn)
            }
        } catch (_: Throwable) {
            // Nothing to do: the fallback worker and the next reminder reconcile still redraw the widget.
        }
    }
}

/**
 * Lets [WidgetRefreshAlarm.onRefresh] wait for the redraw: [DosisWidget] calls [drawn] after every composition with
 * the time its data was read; every waiter that asked before that read completes.
 */
internal object WidgetRedraw {
    private class Waiter(val sinceMs: Long, val done: CompletableDeferred<Unit>)

    private val waiters = ArrayList<Waiter>()

    fun expect(sinceMs: Long): CompletableDeferred<Unit> = synchronized(waiters) {
        CompletableDeferred<Unit>().also { waiters += Waiter(sinceMs, it) }
    }

    fun drawn(loadedAtMs: Long) {
        val ready = synchronized(waiters) {
            waiters.filter { it.sinceMs <= loadedAtMs }.also { waiters.removeAll(it.toSet()) }
        }
        ready.forEach { it.done.complete(Unit) }
    }

    fun forget(done: CompletableDeferred<Unit>) {
        synchronized(waiters) { waiters.removeAll { it.done === done } }
    }

    /** For tests. */
    fun pending(): Int = synchronized(waiters) { waiters.size }
}
