package com.hazzatur.dosis.widget

import android.app.KeyguardManager
import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.ActionCallback
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.sync.SyncReason
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The widget's parameters for [TakeCallback].
 *
 * FROZEN (redteam L4): launchers keep old RemoteViews, which call the callback BY NAME with these keys. Never rename
 * [TakeCallback] (FQCN `com.hazzatur.dosis.widget.TakeCallback`), [PLANNED_AT] ("dosis.take.plannedAt") or [IDS]
 * ("dosis.take.ids"), and never change their value types (Long; String of ids joined by '\n').
 */
internal object TakeParams {
    val PLANNED_AT = ActionParameters.Key<Long>("dosis.take.plannedAt")
    val IDS = ActionParameters.Key<String>("dosis.take.ids")

    fun of(plannedAt: Long, ids: List<String>): ActionParameters =
        actionParametersOf(PLANNED_AT to plannedAt, IDS to joinIds(ids))

    fun joinIds(ids: List<String>): String = ids.sorted().joinToString("\n")
    fun splitIds(s: String): List<String> = s.split('\n').filter { it.isNotEmpty() }.sorted()
}

/**
 * Tap on the widget's Take button: logs the rendered slot as TAKEN only if that is still exactly what a fresh look at
 * the data offers. Runs in Glance's own receiver (`exported=false`, `goAsync`), also in a cold process.
 *
 * Phases (plan-final W, redteam H2/M2, advice-android W5):
 * 1. ≤ 3 s: keyguard locked → no write (fail closed); app lock on or the switch off → no write; when sync is
 *    configured, pull first (≤ 2.5 s, offline = local data); then reload and recompute the offer with the current
 *    clock. Anything other than the same slot with the same ids → no write.
 * 2. `takeSlotIfExactly` under [NonCancellable]: one transaction, then the awaited reminder reconcile (silences the
 *    ring once every ringing slot is handled, clears the notification, re-arms the alarm). Never `AlarmService.silence()`.
 * 3. ≤ 4 s: push now (`sync.runOnce(USER)`), so another phone stops ringing even if this process is reaped after.
 * 4. Await a DIRECT update of this widget ("Logged at …" or "Not logged. Open Dosis.").
 *
 * Never throws; never logs health data (fixed codes only). One tap at a time in the process ([mutex]): a double tap
 * finds the ids already TAKEN and writes nothing. It never starts an activity (background-start rules).
 *
 * Public with a no-arg constructor and [Keep]: Glance instantiates it by name, and R8 must not strip or rename it.
 */
@Keep
class TakeCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            val plannedAt = parameters[TakeParams.PLANNED_AT]
            val ids = parameters[TakeParams.IDS]?.let(TakeParams::splitIds).orEmpty()
            val outcome = mutex.withLock { take(context, plannedAt, ids) }
            Log.i(TAG, outcome.code)
        } catch (e: Throwable) {
            // Includes cancellation: Glance would log the exception with its message otherwise.
            runCatching { Log.w(TAG, "take failed (${e::class.simpleName})") }
        } finally {
            // The widget must show the truth after every tap, written or not.
            withContext(NonCancellable) { WidgetUpdater.refreshNow(context, glanceId) }
        }
    }

    /** Fixed log codes (no data). */
    enum class Outcome(val code: String) {
        GO("take: go"),
        TAKEN("take: taken"),
        NO_PARAMS("take: refused no_params"),
        KEYGUARD("take: refused keyguard"),
        LOCKED("take: refused app_lock"),
        SWITCH_OFF("take: refused switch_off"),
        TIMEOUT("take: refused timeout"),
        STALE("take: refused stale"),
        ALREADY_TAKEN("take: none already_taken"),
        WRITE_REFUSED("take: refused write"),
    }

    private suspend fun take(context: Context, plannedAt: Long?, ids: List<String>): Outcome {
        val g = context.graph
        if (plannedAt == null || ids.isEmpty()) return refuse(context, Outcome.NO_PARAMS)
        if (keyguardLocked(context)) return refuse(context, Outcome.KEYGUARD)

        // Phase 1: guards, pull, fresh offer (a timeout is a refusal).
        val phase1 = withTimeoutOrNull(PHASE1_MS) {
            val s = g.settings.current()
            when {
                s.appLockEnabled -> Outcome.LOCKED
                !s.widgetTakeButton -> Outcome.SWITCH_OFF
                else -> {
                    // Not configured → returns OFF at once. Offline or slow → local data.
                    withTimeoutOrNull(PULL_MS) { g.sync.runOnce(SyncReason.USER) }
                    val fresh = WidgetData.snapshot(g, s.widgetTakeButton, s.appLockEnabled, System.currentTimeMillis()).offer
                    if (fresh != null && fresh.plannedAt == plannedAt && fresh.ids == ids) Outcome.GO else Outcome.STALE
                }
            }
        } ?: Outcome.TIMEOUT
        if (phase1 != Outcome.GO) {
            // A stale tap whose doses are all TAKEN (double tap, or logged on another phone): nothing went wrong.
            if (phase1 == Outcome.STALE && allTaken(context, ids)) return Outcome.ALREADY_TAKEN
            return refuse(context, phase1)
        }

        // Phase 2: the write and its awaited reconcile can't be cancelled half-way.
        val written = withContext(NonCancellable) {
            val rows = g.repo.takeSlotIfExactly(plannedAt, ids)
            if (rows != null) {
                // The same time Today shows for these doses (their actualAt).
                val at = runCatching { g.db.doses().byIds(ids).firstNotNullOfOrNull { it.actualAt } }.getOrNull()
                WidgetTakeMarks.setLogged(context, at ?: System.currentTimeMillis(), ids)
            }
            rows
        }
        if (written == null) {
            return if (allTaken(context, ids)) Outcome.ALREADY_TAKEN else refuse(context, Outcome.WRITE_REFUSED)
        }

        // Phase 3: push now; requestSoon() (from the write) and its WorkManager fallback remain if this times out.
        withTimeoutOrNull(PUSH_MS) { g.sync.runOnce(SyncReason.USER) }
        return Outcome.TAKEN
    }

    private suspend fun allTaken(context: Context, ids: List<String>): Boolean = runCatching {
        val rows = context.graph.db.doses().byIds(ids)
        rows.size == ids.size && rows.all { !it.deleted && it.status == DoseStatus.TAKEN }
    }.getOrDefault(false)

    private fun refuse(context: Context, why: Outcome): Outcome {
        WidgetTakeMarks.setRefused(context, System.currentTimeMillis())
        return why
    }

    companion object {
        private const val TAG = "DosisWidget"
        const val PHASE1_MS = 3_000L
        const val PULL_MS = 2_500L
        const val PUSH_MS = 4_000L

        /** One widget tap at a time in this process. */
        private val mutex = Mutex()

        /** Fail closed: if the keyguard state can't be read, treat the phone as locked. */
        fun keyguardLocked(context: Context): Boolean = runCatching {
            context.getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked
        }.getOrDefault(true)
    }
}
