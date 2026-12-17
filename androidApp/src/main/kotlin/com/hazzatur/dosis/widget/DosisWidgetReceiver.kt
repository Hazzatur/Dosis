package com.hazzatur.dosis.widget

import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Home-screen widget receiver (see [DosisWidget]).
 *
 * v0.8: also receives the widget's own REFRESH alarm ([WidgetRefreshAlarm]). That broadcast is handled here only
 * (never passed to Glance, which would call `goAsync` a second time); nothing is read from its intent.
 */
class DosisWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DosisWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetRefreshAlarm.ACTION_REFRESH) {
            super.onReceive(context, intent)
            return
        }
        val pending = runCatching { goAsync() }.getOrNull()
        val app = context.applicationContext
        try {
            scope.launch {
                try {
                    WidgetRefreshAlarm.onRefresh(app)
                } catch (_: Throwable) {
                    // onRefresh never throws; belt and braces.
                } finally {
                    runCatching { pending?.finish() }
                }
            }
        } catch (_: Throwable) {
            runCatching { pending?.finish() }
        }
    }

    /** The last Dosis widget was removed: drop its alarm so it never starts the app for nothing. */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefreshAlarm.cancel(context)
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
