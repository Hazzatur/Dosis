package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.hazzatur.dosis.data.AppSettings

/**
 * Platform-only rows inside the shared Settings screen. Android: `AndroidSettingsSlots` (androidApp/.../platform/)
 * with PhoneChecks + CheckRow, WidgetSettings, LockSettings, the ringtone picker + CustomSoundButton and
 * AutoBackupFolderRow, all unchanged; since v0.6 the connect dialog's QR scanner. Every slot renders nothing by default.
 */
interface SettingsSlots {
    /** Inside the reliability card: one row per check that can stop a reminder (Android: PhoneChecks). */
    @Composable
    fun ReliabilityChecks() {}

    /** Extra "fix it" links under the reliability card (Android: "dontkillmyapp.com"). */
    @Composable
    fun ReliabilityLinks() {}

    /** Whole sections after Appearance (Android: widget settings, app lock). */
    @Composable
    fun AfterAppearance() {}

    /** Reminder sound rows (Android: system ringtone picker + custom sound file). */
    @Composable
    fun SoundRows(settings: AppSettings) {}

    /** Under the backup buttons (Android: daily copy to a folder). */
    @Composable
    fun BackupExtras(enabled: Boolean) {}

    /**
     * In the sync connect dialog, under "Paste connect code" (Android: "Scan QR code", only on devices with a camera).
     * [onCode] gets a scanned `dosis1:` connect code; the dialog fills its two fields with it exactly like a paste and
     * never advances by itself. Desktop and web: nothing.
     */
    @Composable
    fun ConnectScan(enabled: Boolean, onCode: (String) -> Unit) {}

    /**
     * Asks the device owner to confirm (Android: the screen lock, whenever the phone has one) before a secret is shown.
     * Returns a launcher that resumes with true when confirmed or when the device has no lock, false when refused;
     * null where there is nothing to ask (desktop, web): the caller then relies on its own confirm dialog.
     */
    @Composable
    fun rememberConfirmOwner(): (suspend () -> Boolean)? = null
}

/** Renders nothing in every slot (tests, and platforms without extras). */
object NoSettingsSlots : SettingsSlots

val LocalSettingsSlots = staticCompositionLocalOf<SettingsSlots> { NoSettingsSlots }
