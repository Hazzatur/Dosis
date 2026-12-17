package com.hazzatur.dosis.reminders

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.shared.db.DoseEntity
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Runs [block] off the main thread while keeping the receiver alive (goAsync has a ~10 s budget). */
private fun BroadcastReceiver.async(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    context.graph.scope.launch {
        try {
            withTimeoutOrNull(9_000) { block() }
        } catch (e: Exception) {
            Log.e("Dosis", "receiver failed", e)
        } finally {
            pending.finish()
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_FIRE = "com.hazzatur.dosis.action.ALARM_FIRE"
        const val ACTION_TEST = "com.hazzatur.dosis.action.ALARM_TEST"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_FIRE -> async(context) { context.graph.scheduler.fire() }
            ACTION_TEST -> async(context) { context.graph.notifications.showTest() }
        }
    }
}

/** Notification buttons. Not exported; reached only via our own immutable PendingIntents. */
class DoseActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_TAKE_ALL = "com.hazzatur.dosis.action.TAKE_ALL"
        const val ACTION_SNOOZE = "com.hazzatur.dosis.action.SNOOZE"
        private const val EXTRA_SLOT = "slot"
        private const val EXTRA_PERSON = "person"
        /** v0.7: the dose ids the notification showed; its Take logs exactly these (RT C4). Absent = a v0.6 notification. */
        private const val EXTRA_IDS = "ids"

        /** [personKey] null = the person-free (v0.6) form; [ids] = what the notification shows (Take only). */
        fun pending(
            context: Context, action: String, plannedAt: Long, personKey: String? = null, ids: List<String>? = null,
        ): PendingIntent = PendingIntent.getBroadcast(
            context,
            (plannedAt / 60_000L).toInt() * 4 + action.hashCode().mod(4),
            Intent(context, DoseActionReceiver::class.java).setAction(action).putExtra(EXTRA_SLOT, plannedAt)
                .apply {
                    if (personKey != null) putExtra(EXTRA_PERSON, personKey)
                    if (ids != null) putExtra(EXTRA_IDS, ids.toTypedArray())
                }
                // Distinct data so PendingIntents for different slots and people never collapse into one.
                .setData(android.net.Uri.parse(DoseActions.dataUri(plannedAt, personKey, action))),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        val slot = intent.getLongExtra(EXTRA_SLOT, -1L).takeIf { it > 0 } ?: return
        val key = intent.getStringExtra(EXTRA_PERSON)
        val g = context.graph
        val ops = object : DoseActions.Ops {
            override suspend fun takeShown(ids: List<String>) = g.repo.takeShown(ids)
            override suspend fun takeAllInSlotOrNull(plannedAt: Long) = g.repo.takeAllInSlotOrNull(plannedAt)
            override suspend fun snooze(plannedAt: Long, minutes: Int, personId: String?) = g.repo.snoozeSlot(plannedAt, minutes, personId)
            override suspend fun snoozeMinutes() = g.settings.current().snoozeMinutes
            override fun silence() = AlarmService.silence(context)
            override suspend fun refreshSlot(plannedAt: Long, drop: Collection<String>, dropAll: Boolean) = g.scheduler.refreshSlot(plannedAt, drop, dropAll)
            override suspend fun repostRefused(plannedAt: Long, personKey: String?) = g.scheduler.repostRefused(plannedAt, personKey)
            override suspend fun reconcile() = g.scheduler.reconcile()
        }
        when (intent.action) {
            // Silence only after a successful write: a refused Take keeps ringing (RT C4).
            ACTION_TAKE_ALL -> {
                val ids = intent.getStringArrayExtra(EXTRA_IDS)?.toList()
                async(context) { DoseActions.take(slot, key, ids, ops) }
            }
            ACTION_SNOOZE -> {
                AlarmService.silence(context)
                async(context) { DoseActions.snooze(slot, key, ops) }
            }
        }
    }
}

/** What the notification buttons do (plan v0.7 §5.2). Pure over [Ops], so it is unit-tested. */
/** The repository / scheduler / alarm calls behind the notification and alarm-page buttons (fakes in tests). */
internal interface SlotActionOps {
    /** `repo.takeShown`: null = refused (the ids span 2+ people), nothing written. */
    suspend fun takeShown(ids: List<String>): List<DoseEntity>?
    /** `repo.takeAllInSlotOrNull`: the guarded legacy take (null = the slot holds 2+ people's doses). */
    suspend fun takeAllInSlotOrNull(plannedAt: Long): List<DoseEntity>?
    suspend fun snooze(plannedAt: Long, minutes: Int, personId: String?)
    /** `AlarmService.silence`. */
    fun silence()
    /** `scheduler.refreshSlot`. */
    suspend fun refreshSlot(plannedAt: Long, drop: Collection<String> = emptyList(), dropAll: Boolean = false)
    suspend fun reconcile()
}

internal object DoseActions {
    interface Ops : SlotActionOps {
        suspend fun snoozeMinutes(): Int
        /** `scheduler.repostRefused`. */
        suspend fun repostRefused(plannedAt: Long, personKey: String?)
    }

    /** `dosis://slot/<minute ms>/<person>/<action>`; the v0.6 form without a person. */
    fun dataUri(plannedAt: Long, personKey: String?, action: String): String =
        if (personKey == null) "dosis://slot/$plannedAt/$action"
        else "dosis://slot/$plannedAt/${java.net.URLEncoder.encode(personKey, "UTF-8")}/$action"

    /**
     * Take: log exactly the shown [ids] (no ids = a notification from before the update: the guarded legacy take).
     * Logged (even nothing left to log) → silence + refresh the slot's notifications. Refused (the doses span 2+
     * people) → nothing written, nothing cancelled, nothing silenced: the notification is posted again saying so.
     * @return true when it was logged.
     */
    suspend fun take(plannedAt: Long, personKey: String?, ids: List<String>?, ops: Ops): Boolean {
        val taken = if (!ids.isNullOrEmpty()) ops.takeShown(ids) else ops.takeAllInSlotOrNull(plannedAt)
        if (taken != null) {
            ops.silence()
            ops.refreshSlot(plannedAt)
        } else {
            ops.repostRefused(plannedAt, personKey)
        }
        ops.reconcile()
        return taken != null
    }

    /** Snooze this person's doses of the slot (all of them for a person-free notification); its notification goes. */
    suspend fun snooze(plannedAt: Long, personKey: String?, ops: Ops) {
        ops.snooze(plannedAt, ops.snoozeMinutes(), PersonSlots.personIdOf(personKey))
        if (personKey == null) ops.refreshSlot(plannedAt, dropAll = true) else ops.refreshSlot(plannedAt, drop = listOf(personKey))
        ops.reconcile()
    }
}

/** Re-arm after reboot, app update, clock/time-zone change, or exact-alarm permission grant. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        async(context) {
            context.graph.notifications.ensureChannels()
            context.graph.repo.extendHorizons()
            context.graph.scheduler.reconcile()
        }
    }
}

/** Safety net: every few hours make sure the next alarm is armed and horizons are extended. */
class WatchdogWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        applicationContext.graph.repo.extendHorizons()
        applicationContext.graph.scheduler.reconcile()
        return Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "watchdog", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WatchdogWorker>(6, TimeUnit.HOURS).build(),
            )
        }
    }
}
