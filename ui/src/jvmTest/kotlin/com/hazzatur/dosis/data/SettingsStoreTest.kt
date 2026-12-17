package com.hazzatur.dosis.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hazzatur.dosis.testing.MemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** SettingsStore moved to :ui: the DataStore key names and defaults must stay exactly v0.4's (installed phones). */
class SettingsStoreTest {
    @Test fun defaults() = runTest {
        assertEquals(AppSettings(), SettingsStore(MemoryPreferences()).current())
    }

    @Test fun settersWriteTheV04KeyNames() = runTest {
        val ds = MemoryPreferences()
        val s = SettingsStore(ds)
        s.setTheme(ThemeMode.OLED); s.setAccent(0xFF1E88E5L); s.setDynamic(true); s.setTempUnit(TempUnit.F)
        s.setRealert(15, 3); s.setSnooze(30); s.setOnboarded(); s.setRemindersOnThisDevice(false)
        s.setAutoBackupFolder("content://tree/x"); s.setAppLock(true); s.setLockScreenShowsNames(false); s.setWidgetHideNames(false)
        s.setSound(ReminderStyle.NOTIFICATION, "content://sound/1", false)
        val p = ds.data.first()
        assertEquals("OLED", p[stringPreferencesKey("theme")])
        assertEquals(0xFF1E88E5L, p[longPreferencesKey("accent")])
        assertEquals(true, p[booleanPreferencesKey("dynamic")])
        assertEquals("F", p[stringPreferencesKey("temp")])
        assertEquals("NOTIFICATION", p[stringPreferencesKey("reminder_style")])
        assertEquals("content://sound/1", p[stringPreferencesKey("sound_uri")])
        assertEquals(false, p[booleanPreferencesKey("vibrate")])
        assertEquals(15, p[intPreferencesKey("realert")])
        assertEquals(3, p[intPreferencesKey("max_alerts")])
        assertEquals(30, p[intPreferencesKey("snooze")])
        assertEquals(2, p[intPreferencesKey("channel_rev")])
        assertEquals(true, p[booleanPreferencesKey("onboarded")])
        assertEquals(false, p[booleanPreferencesKey("reminders_on_this_device")])
        assertEquals("content://tree/x", p[stringPreferencesKey("auto_backup_folder")])
        assertEquals(true, p[booleanPreferencesKey("app_lock")])
        assertEquals(false, p[booleanPreferencesKey("lock_screen_names")])
        assertEquals(false, p[booleanPreferencesKey("widget_hide_names")])
        val c = s.current()
        assertEquals(ThemeMode.OLED, c.themeMode)
        assertEquals(ReminderStyle.NOTIFICATION, c.reminderStyle)
        assertEquals(2, c.channelRevision)
        assertEquals(true, c.onboarded)
    }

    @Test fun deviceIdIsStableUntilReset() = runTest {
        val ds = MemoryPreferences()
        val s = SettingsStore(ds)
        val id = s.deviceId()
        assertEquals(id, s.deviceId())
        assertEquals(id, ds.data.first()[stringPreferencesKey("device_id")])
        val other = s.resetDeviceId()
        assertEquals(other, s.deviceId())
    }

    @Test fun unknownEnumValuesFallBackToDefaults() = runTest {
        val ds = MemoryPreferences()
        ds.updateData { it.toMutablePreferences().apply { this[stringPreferencesKey("theme")] = "NEON" } }
        assertEquals(ThemeMode.SYSTEM, SettingsStore(ds).current().themeMode)
    }
}
