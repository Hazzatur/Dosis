package com.hazzatur.dosis

import android.content.Context
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.MedDot
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.common.formatTime
import com.hazzatur.dosis.ui.lock.LockPolicy
import com.hazzatur.dosis.ui.text.AndroidDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The alarm path (the reminders and widget packages, which v0.5 must not change) calls these :ui symbols. This test calls or
 * references each one with its v0.4 signature, so a refactor that breaks one fails here, not on a ringing phone.
 *
 * formatTime(Context, Long) needs a real Context (android.jar stubs throw in unit tests and Robolectric is not
 * used): its signature is pinned by a function reference, its body by comparing the source with v0.4's, and the
 * 12 h / 24 h output is checked with the same java.text patterns DateFormat.getTimeFormat returns ("h:mm a" /
 * "HH:mm"). The emulator gate (G1) covers the real device output.
 */
class ReminderApiSurfaceTest {
    @Test fun formatTimeKeepsItsSignatureAndV04Body() {
        val f: (Context, Long) -> String = ::formatTime
        assertTrue(f.toString().isNotEmpty())
        val root = listOf(File("."), File("..")).first { File(it, "ui/src").isDirectory }
        val src = File(root, "ui/src/androidMain/kotlin/com/hazzatur/dosis/ui/common/Common.android.kt").readText()
        assertTrue(
            src.contains(
                "fun formatTime(context: Context, epochMs: Long): String =\n" +
                    "    android.text.format.DateFormat.getTimeFormat(context).format(Date(epochMs))"
            ),
            "ui.common.formatTime must keep its v0.4 body (system 12/24 h setting)",
        )
    }

    @Test fun twelveAndTwentyFourHourPatterns() {
        // What DateFormat.getTimeFormat(context) builds for each system setting in en-US.
        val at = java.time.ZonedDateTime.of(2026, 12, 14, 21, 5, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("9:05 PM", java.text.SimpleDateFormat("h:mm a", Locale.US).format(java.util.Date(at)))
        assertEquals("21:05", java.text.SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date(at)))
        // The shared UI's time text is formatTime itself on Android (no second implementation).
        var seen = 0L
        val t = AndroidDateTimeText(timeOf = { seen = it; "x" }, is24 = { true }, bestPattern = { _, s -> s }, relative = { _, _ -> "" })
        assertEquals("x", t.time(at))
        assertEquals(at, seen)
        assertTrue(t.is24Hour)
        assertFalse(AndroidDateTimeText(timeOf = { "" }, is24 = { false }, bestPattern = { _, s -> s }, relative = { _, _ -> "" }).is24Hour)
    }

    @Test fun amountTextFollowsTheDefaultLanguage() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("es-MX"))
            assertEquals("2 tabletas", amountText(2.0, "tablet"))
            Locale.setDefault(Locale.US)
            assertEquals("2 tablets", amountText(2.0, "tablet"))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun composablesKeepTheirSignatures() {
        val medDot: @Composable (Long?, Modifier) -> Unit = { argb, m -> MedDot(argb, m) }
        val card: @Composable (Modifier, Color?, @Composable ColumnScope.() -> Unit) -> Unit = { m, c, content -> DosisCard(m, c, content) }
        val title: @Composable (String, Modifier) -> Unit = { s, m -> SectionTitle(s, m) }
        val theme: @Composable (AppSettings, @Composable () -> Unit) -> Unit = { s, content -> DosisTheme(s, content) }
        assertEquals(4, listOf(medDot, card, title, theme).size)
    }

    @Test fun lockPolicy() {
        assertTrue(LockPolicy.isLocked(lockEnabled = true, onboarded = true, unlockedThisSession = false))
        assertFalse(LockPolicy.isLocked(lockEnabled = true, onboarded = false, unlockedThisSession = false))
        assertTrue(LockPolicy.alarmShowsNames(namesOnLockScreen = false, appLockEnabled = true, keyguardLocked = false))
        assertFalse(LockPolicy.alarmShowsNames(namesOnLockScreen = true, appLockEnabled = true, keyguardLocked = true))
        assertTrue(LockPolicy.shouldRelock(0L, LockPolicy.RELOCK_AFTER_MS))
    }

    private class MemoryPreferences : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    @Test fun settingsStoreAndTypes() = runTest {
        val s = SettingsStore(MemoryPreferences())
        val defaults: AppSettings = s.current()
        assertEquals(AppSettings(), defaults)
        assertEquals(ReminderStyle.ALARM, defaults.reminderStyle)
        assertEquals(listOf("ALARM", "NOTIFICATION"), ReminderStyle.entries.map { it.name })
        // Every member the alarm path uses (Notifications, ReminderScheduler, AlarmActivity/Service, widget).
        s.setSound(ReminderStyle.NOTIFICATION, null, true)
        s.setWidgetHideNames(false)
        val now: AppSettings = s.flow.first()
        assertEquals(2, now.channelRevision)
        assertEquals(ReminderStyle.NOTIFICATION, now.reminderStyle)
        assertFalse(now.widgetHideNames)
        assertEquals(10, now.snoozeMinutes)
        assertEquals(10, now.realertMinutes)
        assertEquals(4, now.maxAlerts)
        assertTrue(now.remindersOnThisDevice)
        assertTrue(now.lockScreenShowsNames)
        assertFalse(now.appLockEnabled)
        assertEquals(null, now.soundUri)
        assertTrue(now.vibrate)
    }
}
