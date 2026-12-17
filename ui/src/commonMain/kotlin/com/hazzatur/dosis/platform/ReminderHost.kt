package com.hazzatur.dosis.platform

import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.StringResource

/**
 * The platform's reminder engine as the shared UI sees it. Android: `AndroidReminderHost` (androidApp/.../platform/)
 * over ReminderScheduler / Notifications / AlarmService, which stay Android-only and unchanged.
 * Every method is fire-and-forget safe: it never throws.
 */
interface ReminderHost {
    /** True while a reminder (or the test alarm) is ringing on this device (Android: AlarmService.ringing != null). */
    val ringing: StateFlow<Boolean>

    /** When the next reminder is armed (epoch ms), or null when nothing is armed. */
    fun nextAlarmAt(): Long?

    /** Re-plans every reminder after a data or settings change. */
    suspend fun reconcile()

    /** The reminder sound, style or vibration changed: rebuild what depends on it (Android: channels), then reconcile. */
    suspend fun soundChanged()

    /** Shows a test reminder now (Settings → "Test reminder"). */
    suspend fun showTest()

    /**
     * One honest line about how reminders work on this platform ("rings only while this tab is open"), or null
     * where there is nothing to add (Android).
     */
    val honestyText: StringResource?
}
