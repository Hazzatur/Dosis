package com.hazzatur.dosis.platform

import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.reminders.AlarmService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.jetbrains.compose.resources.StringResource

// Owner: lead (A6). Reads reminders/** (AlarmService, ReminderScheduler, Notifications) without changing them.
class AndroidReminderHost(private val graph: AppGraph) : ReminderHost {
    override val ringing: StateFlow<Boolean> =
        AlarmService.ringing.map { it != null }.stateIn(graph.scope, SharingStarted.Eagerly, AlarmService.ringing.value != null)

    override fun nextAlarmAt(): Long? = graph.scheduler.nextAt

    override suspend fun reconcile() = safely { graph.scheduler.reconcile() }

    override suspend fun soundChanged() = safely {
        graph.notifications.ensureChannels()
        graph.scheduler.reconcile()
    }

    override suspend fun showTest() = safely { graph.notifications.showTest() }

    override val honestyText: StringResource? get() = null

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Dosis", "reminder host: ${e::class.simpleName}")
        }
    }
}
