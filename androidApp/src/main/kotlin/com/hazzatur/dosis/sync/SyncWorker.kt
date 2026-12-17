package com.hazzatur.dosis.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import kotlinx.coroutines.CancellationException

/**
 * WorkManager entry for sync: "sync-soon" (fallback after a local change, in case the process died
 * before the in-process debounce ran) and "sync-periodic" (hourly). It only delegates to
 * [SyncController] (same mutex as every other run). Input data holds only [KEY_KIND], never the URL
 * or token (WorkManager's database is copied by device-transfer). Nothing is logged here.
 *
 * Work is never expedited: the fast path is the in-process debounce, so a 30 s delayed fallback is
 * enough. [getForegroundInfo] is still implemented because WorkManager requires it for expedited work
 * on API ≤ 30 and calls it if anyone ever marks this work expedited.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val periodic = inputData.getString(KEY_KIND) == KIND_PERIODIC
        val state = try {
            applicationContext.graph.sync.runFromWorker(periodic)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            SyncState.ERROR
        }
        // Retry only transient failures of the one-shot fallback; the hourly work just waits for its next run.
        return if (state == SyncState.OFFLINE && !periodic && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.sync_channel_name), NotificationManager.IMPORTANCE_MIN))
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(ctx.getString(R.string.sync_notification_syncing))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, n)
    }

    companion object {
        const val KEY_KIND = "kind"
        const val KIND_SOON = "soon"
        const val KIND_PERIODIC = "periodic"
        private const val MAX_RETRIES = 5
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 7301
    }
}
