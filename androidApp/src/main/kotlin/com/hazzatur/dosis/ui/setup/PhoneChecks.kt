package com.hazzatur.dosis.ui.setup

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.annotation.StringRes
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.graph

/**
 * Everything on the phone that can stop a reminder from ringing, and how to fix each one.
 * Shared by the first-launch setup wizard and the "Will reminders ring?" card in Settings.
 */
object PhoneChecks {
    enum class Kind { NOTIFICATIONS, EXACT, BATTERY, FULL_SCREEN, ALARM_VOLUME, XIAOMI_AUTOSTART, XIAOMI_LOCK }

    /** [ok] null = can't be read on this phone (the user has to check it by hand). */
    class Check(val kind: Kind, @StringRes val label: Int, val ok: Boolean?, val fix: (Context) -> Unit)

    /** The checks that apply to this phone, Android version and reminder style. */
    fun all(context: Context, style: ReminderStyle): List<Check> = buildList {
        add(Check(Kind.NOTIFICATIONS, R.string.rel_notifications, notifications(context), ::openNotificationSettings))
        if (Build.VERSION.SDK_INT >= 31) add(Check(Kind.EXACT, R.string.rel_exact, exactAlarms(context), ::openExactAlarmSettings))
        add(Check(Kind.BATTERY, R.string.rel_battery, battery(context), ::requestBatteryExemption))
        if (style == ReminderStyle.ALARM) {
            if (Build.VERSION.SDK_INT >= 34) add(Check(Kind.FULL_SCREEN, R.string.rel_fullscreen, fullScreen(context), ::openFullScreenSettings))
            add(Check(Kind.ALARM_VOLUME, R.string.rel_alarm_volume, alarmVolumeOn(context), ::showAlarmVolumePanel))
        }
        if (isXiaomi) {
            add(Check(Kind.XIAOMI_AUTOSTART, R.string.rel_xiaomi_autostart, Miui.autostart(context), ::openXiaomiAutostart))
            add(Check(Kind.XIAOMI_LOCK, R.string.rel_xiaomi_lock, Miui.lockScreen(context), ::openXiaomiPermissions))
        }
    }

    val isXiaomi: Boolean get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    /** Permission granted AND not switched off in the app's notification settings. */
    fun notifications(context: Context) = context.graph.notifications.canPost() &&
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    fun exactAlarms(context: Context) = context.graph.scheduler.canExact()

    fun battery(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun fullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** Loud enough to hear from another room: at least a third of the maximum. */
    fun alarmVolumeOn(context: Context): Boolean {
        val audio = context.getSystemService(AudioManager::class.java)
        return isLoudEnough(audio.getStreamVolume(AudioManager.STREAM_ALARM), audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
    }

    fun isLoudEnough(level: Int, max: Int) = level > 0 && level * 3 >= max

    /**
     * Xiaomi's own permissions (MIUI/HyperOS). They are app-ops with private numbers, so reading
     * them is best effort: null means "can't tell on this phone".
     */
    object Miui {
        private const val OP_AUTO_START = 10008
        private const val OP_SHOW_WHEN_LOCKED = 10020
        private const val OP_BACKGROUND_START_ACTIVITY = 10021

        fun autostart(context: Context) = check(context, OP_AUTO_START)

        /** "Show on Lock screen" and "Display pop-up windows while running in the background". */
        fun lockScreen(context: Context): Boolean? {
            val a = check(context, OP_SHOW_WHEN_LOCKED)
            val b = check(context, OP_BACKGROUND_START_ACTIVITY)
            return if (a == null || b == null) null else a && b
        }

        private fun check(context: Context, op: Int): Boolean? {
            if (!isXiaomi) return null
            return runCatching {
                val ops = context.getSystemService(AppOpsManager::class.java)
                val m = AppOpsManager::class.java.getMethod(
                    "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
                )
                (m.invoke(ops, op, Process.myUid(), context.packageName) as Int) == AppOpsManager.MODE_ALLOWED
            }.getOrNull()
        }
    }

    // ---- Fixes: each opens the most specific system screen available, falling back to App info.

    fun openNotificationSettings(context: Context) = start(context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= 31) start(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg(context)))
    }

    fun requestBatteryExemption(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg(context))
        if (!tryStart(context, direct)) start(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    fun openFullScreenSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= 34) start(context, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg(context)))
    }

    /** Shows the system volume panel on the alarm stream. */
    fun showAlarmVolumePanel(context: Context) {
        context.getSystemService(AudioManager::class.java)
            .adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    fun openXiaomiAutostart(context: Context) {
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        if (!tryStart(context, i)) openXiaomiPermissions(context)
    }

    /** MIUI/HyperOS "Other permissions" screen (lock screen, background pop-ups). */
    fun openXiaomiPermissions(context: Context) {
        val miui = Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", context.packageName)
        if (!tryStart(context, miui)) openAppDetails(context)
    }

    fun openAppDetails(context: Context) {
        tryStart(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(context)))
    }

    fun openDontKillMyApp(context: Context) {
        tryStart(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com/" + Build.MANUFACTURER.lowercase())))
    }

    private fun pkg(context: Context) = Uri.parse("package:${context.packageName}")

    private fun start(context: Context, intent: Intent) {
        if (!tryStart(context, intent)) openAppDetails(context)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = runCatching {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.isSuccess
}
