package com.hazzatur.dosis.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.updateAll
import com.hazzatur.dosis.graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Refreshes the home-screen widget. Called after every reminder reconcile, so [refresh] must return
 * immediately, never throw and never be awaited: it only queues work in the app scope.
 *
 * A burst of calls (e.g. "Take all" → several reconciles) is coalesced into one update after [DEBOUNCE_MS].
 */
class WidgetUpdater(context: Context) {
    private val app = context.applicationContext
    private val queued = AtomicBoolean(false)

    fun refresh() {
        if (!queued.compareAndSet(false, true)) return // one update is already queued; it will read the latest data
        try {
            app.graph.scope.launch {
                try {
                    delay(DEBOUNCE_MS)
                } finally {
                    queued.set(false) // changes after this point queue another update
                }
                runCatching {
                    // A running widget session recomposes from this signal; updateAll starts one when none is running.
                    _ticks.value = _ticks.value + 1
                    DosisWidget().updateAll(app)
                }
            }
        } catch (_: Throwable) {
            queued.set(false)
        }
    }

    companion object {
        const val DEBOUNCE_MS = 750L

        /**
         * Redraws ONE widget now and waits for Glance to take the update (no debounce). For the Take callback: the
         * debounced [refresh] would run after the broadcast's `goAsync` ended, when a cold process may already be
         * cached or frozen (advice-android W5c). Never throws.
         */
        suspend fun refreshNow(context: Context, id: GlanceId) {
            runCatching {
                _ticks.value = _ticks.value + 1
                DosisWidget().update(context.applicationContext, id)
            }
        }

        /** Redraws every Dosis widget now (from [WidgetRefreshWorker]). Never throws. */
        suspend fun refreshAllNow(context: Context) {
            runCatching {
                _ticks.value = _ticks.value + 1
                DosisWidget().updateAll(context.applicationContext)
            }
        }

        private val _ticks = MutableStateFlow(0L)

        /** Bumped on every refresh: the widget's content reloads its data when this changes. */
        internal val ticks: StateFlow<Long> = _ticks
    }
}
