package com.hazzatur.dosis.widget

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Source scan of widget/ (advice-platform 1, 3, 4; redteam H3): the widget may only post plain RTC alarms
 * (setExact / setWindow) and cancel them. Anything that wakes the device or is Doze-exempt shares the per-app alarm
 * quota with the reminders and is banned, in code and comments alike.
 */
class WidgetAlarmSourceTest {
    private val dir = listOf(
        File("src/main/kotlin/com/hazzatur/dosis/widget"),
        File("androidApp/src/main/kotlin/com/hazzatur/dosis/widget"),
    ).first { it.isDirectory }

    private val sources: Map<String, String> =
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.associate { it.name to it.readText() }

    @Test fun noWakingOrDozeExemptAlarms() {
        assertTrue(sources.isNotEmpty())
        val banned = listOf(
            "RTC_WAKEUP", "ELAPSED_REALTIME", "setAlarmClock", "AlarmClockInfo", "AllowWhileIdle",
            "setRepeating", "setInexactRepeating", "AlarmManager.set(", "am.set(",
        )
        for ((name, text) in sources) for (word in banned) {
            assertTrue(word !in text, "$name uses $word")
        }
    }

    @Test fun onlyPlainRtcCalls() {
        val alarm = sources.getValue("WidgetRefreshAlarm.kt")
        val calls = Regex("""am\.(\w+)\(""").findAll(alarm).map { it.groupValues[1] }.toSet()
        assertTrue(calls.isNotEmpty())
        assertTrue(calls.all { it in setOf("setExact", "setWindow", "cancel", "canScheduleExactAlarms") }, "calls: $calls")
        Regex("""am\.set(Exact|Window)\(([^,]+),""").findAll(alarm).forEach {
            assertTrue(it.groupValues[2].trim() == "AlarmManager.RTC", "type ${it.groupValues[2]}")
        }
        // The exact call falls back to a window when the permission is refused.
        assertTrue("catch (_: SecurityException)" in alarm)
    }

    @Test fun pendingIntentIsExplicitImmutableAndCarriesNothing() {
        val alarm = sources.getValue("WidgetRefreshAlarm.kt")
        assertTrue("Intent(context, DosisWidgetReceiver::class.java).setAction(ACTION_REFRESH)" in alarm)
        assertTrue("const val ACTION_REFRESH = \"com.hazzatur.dosis.widget.REFRESH\"" in alarm)
        val getBroadcast = Regex("""PendingIntent\.getBroadcast\(([^)]*\))[^)]*\)""").findAll(alarm).toList()
        assertTrue(getBroadcast.size == 2, "getBroadcast calls: ${getBroadcast.size}")
        getBroadcast.forEach { assertTrue("FLAG_IMMUTABLE" in it.value && "intent(context)" in it.value, it.value) }
        for ((name, text) in sources.filterKeys { it in setOf("WidgetRefreshAlarm.kt", "DosisWidgetReceiver.kt") }) {
            for (word in listOf("putExtra", "getExtra", ".extras", "setData", "Log.")) assertTrue(word !in text, "$name uses $word")
        }
    }

    @Test fun receiverFinishesAndCancelsOnDisabled() {
        val receiver = sources.getValue("DosisWidgetReceiver.kt")
        assertTrue("goAsync()" in receiver)
        assertTrue("finally" in receiver && "pending?.finish()" in receiver)
        assertTrue("super.onDisabled(context)" in receiver && "WidgetRefreshAlarm.cancel(context)" in receiver)
    }
}
