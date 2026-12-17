package com.hazzatur.dosis.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Redraws the widget when what it shows expires: a Take offer at its `validUntil` (the too-close warning starts,
 * another dose comes due, 2 h at most), and the "Logged at" / "Not logged" lines. One unique work, `widget-refresh`
 * (REPLACE: only the latest render's deadline matters). Inexact is fine: the tap re-checks everything anyway.
 * Input data is empty (no ids, no names). Nothing is logged.
 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            WidgetUpdater.refreshAllNow(applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Never retry: the next reminder reconcile or periodic update redraws the widget anyway.
        }
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "widget-refresh"
        private const val SLACK_MS = 1_000L

        @Volatile private var scheduledFor: Long? = null

        /** Queue one redraw at [atMs] (replacing any earlier one); null = nothing to expire. Never throws. */
        fun scheduleAt(context: Context, atMs: Long?) {
            if (atMs == null || atMs == scheduledFor) return
            try {
                val delay = (atMs - System.currentTimeMillis()).coerceAtLeast(0) + SLACK_MS
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UNIQUE_NAME,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<WidgetRefreshWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build(),
                )
                scheduledFor = atMs
            } catch (_: Throwable) {
                // No redraw queued: the widget still redraws on the next reconcile or periodic update.
            }
        }
    }
}
