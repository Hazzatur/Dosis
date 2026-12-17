package com.hazzatur.dosis.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.uuid.Uuid

enum class ThemeMode { SYSTEM, LIGHT, DARK, OLED }
enum class TempUnit { C, F }

/** How reminders are delivered. */
enum class ReminderStyle {
    /** setAlarmClock + alarm audio stream: never deferred, rings through most DND setups. */
    ALARM,
    /** setExactAndAllowWhileIdle + regular notification sound. */
    NOTIFICATION,
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentArgb: Long = DEFAULT_ACCENT,
    val dynamicColor: Boolean = false,
    val tempUnit: TempUnit = TempUnit.C,
    val reminderStyle: ReminderStyle = ReminderStyle.ALARM,
    /** null = system default for the chosen style. */
    val soundUri: String? = null,
    val vibrate: Boolean = true,
    val realertMinutes: Int = 10,
    val maxAlerts: Int = 4,
    val snoozeMinutes: Int = 10,
    val channelRevision: Int = 1,
    val onboarded: Boolean = false,
    /**
     * Only matters while sync is connected: false = this phone tracks but does not ring (e.g. a caregiver's phone).
     * Ignored (always rings) when sync is off.
     */
    val remindersOnThisDevice: Boolean = true,
    /** Periodic copy of the backup file to a user-picked folder (SAF tree URI); null = off. */
    val autoBackupFolder: String? = null,
    val appLockEnabled: Boolean = false,
    /** What the alarm screen shows over the lock screen: true = medicine names, false = only how many. */
    val lockScreenShowsNames: Boolean = true,
    val widgetHideNames: Boolean = true,
    /**
     * Android widget: the optional Take button (v0.6). Off by default; never turned on automatically and never synced
     * (settings are device-local and not in backups).
     */
    val widgetTakeButton: Boolean = false,
    /**
     * v0.7 multi-person, device-local (never synced, not in backups). People this device does NOT ring for (an
     * exclusion list, so a person added on another device rings here until turned off: DECIDED 9). Only used while sync
     * is connected; empty = ring for everyone.
     */
    val ringMutedPeople: Set<String> = emptySet(),
    /** The remembered view filter (see [ViewFilter]); never read by reminders, alerts, the widget or Take rules. */
    val viewFilter: String = "",
    /** The "name this person" prompt was shown, dismissed, or isn't needed (fresh installs, the setup wizard). */
    val personPromptDone: Boolean = false,
    /** Person ids this device has already seen, to announce people added on other devices (DECIDED 9). */
    val knownPeople: Set<String> = emptySet(),
    /**
     * This device has taken its people baseline: everyone it could see once it first fully knew the household was
     * learned silently. Only people appearing after that are announced. Device-local; never synced or backed up.
     */
    val knownPeopleBaseline: Boolean = false,
    /** The one-time hint about filters was shown. */
    val filterHintShown: Boolean = false,
) {
    companion object {
        const val DEFAULT_ACCENT = 0xFF00897BL // teal
    }
}

/**
 * App settings over one Preferences DataStore. Each platform opens that store exactly once and passes it in
 * (Android: the "settings" preferences delegate in androidApp/.../data/AndroidSettings.kt, same file and
 * keys as v0.4). Never open a second DataStore on the same file: the first read throws.
 */
class SettingsStore(private val dataStore: DataStore<Preferences>) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val accent = longPreferencesKey("accent")
        val dynamic = booleanPreferencesKey("dynamic")
        val temp = stringPreferencesKey("temp")
        val style = stringPreferencesKey("reminder_style")
        val sound = stringPreferencesKey("sound_uri")
        val vibrate = booleanPreferencesKey("vibrate")
        val realert = intPreferencesKey("realert")
        val maxAlerts = intPreferencesKey("max_alerts")
        val snooze = intPreferencesKey("snooze")
        val channelRev = intPreferencesKey("channel_rev")
        val onboarded = booleanPreferencesKey("onboarded")
        val deviceId = stringPreferencesKey("device_id")
        val remindersHere = booleanPreferencesKey("reminders_on_this_device")
        val autoBackupFolder = stringPreferencesKey("auto_backup_folder")
        val appLock = booleanPreferencesKey("app_lock")
        val lockNames = booleanPreferencesKey("lock_screen_names")
        val widgetHideNames = booleanPreferencesKey("widget_hide_names")
        val widgetTakeButton = booleanPreferencesKey("widget_take_button")
        val ringMutedPeople = stringSetPreferencesKey("ring_muted_people")
        val viewFilter = stringPreferencesKey("view_filter")
        val personPromptDone = booleanPreferencesKey("person_prompt_done")
        val knownPeople = stringSetPreferencesKey("known_people")
        val knownPeopleBaseline = booleanPreferencesKey("known_people_baseline")
        val filterHintShown = booleanPreferencesKey("filter_hint_shown")
    }

    val flow: Flow<AppSettings> = dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    private fun Preferences.toSettings() = AppSettings(
        themeMode = this[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        accentArgb = this[K.accent] ?: AppSettings.DEFAULT_ACCENT,
        dynamicColor = this[K.dynamic] ?: false,
        tempUnit = this[K.temp]?.let { runCatching { TempUnit.valueOf(it) }.getOrNull() } ?: TempUnit.C,
        reminderStyle = this[K.style]?.let { runCatching { ReminderStyle.valueOf(it) }.getOrNull() } ?: ReminderStyle.ALARM,
        soundUri = this[K.sound],
        vibrate = this[K.vibrate] ?: true,
        realertMinutes = this[K.realert] ?: 10,
        maxAlerts = this[K.maxAlerts] ?: 4,
        snoozeMinutes = this[K.snooze] ?: 10,
        channelRevision = this[K.channelRev] ?: 1,
        onboarded = this[K.onboarded] ?: false,
        remindersOnThisDevice = this[K.remindersHere] ?: true,
        autoBackupFolder = this[K.autoBackupFolder],
        appLockEnabled = this[K.appLock] ?: false,
        lockScreenShowsNames = this[K.lockNames] ?: true,
        widgetHideNames = this[K.widgetHideNames] ?: true,
        widgetTakeButton = this[K.widgetTakeButton] ?: false,
        ringMutedPeople = this[K.ringMutedPeople] ?: emptySet(),
        viewFilter = this[K.viewFilter] ?: "",
        personPromptDone = this[K.personPromptDone] ?: false,
        knownPeople = this[K.knownPeople] ?: emptySet(),
        knownPeopleBaseline = this[K.knownPeopleBaseline] ?: false,
        filterHintShown = this[K.filterHintShown] ?: false,
    )

    suspend fun deviceId(): String {
        val existing = dataStore.data.first()[K.deviceId]
        if (existing != null) return existing
        val id = Uuid.random().toString()
        dataStore.edit { it[K.deviceId] = id }
        return id
    }

    suspend fun setTheme(v: ThemeMode) = dataStore.edit { it[K.theme] = v.name }
    suspend fun setAccent(v: Long) = dataStore.edit { it[K.accent] = v }
    suspend fun setDynamic(v: Boolean) = dataStore.edit { it[K.dynamic] = v }
    suspend fun setTempUnit(v: TempUnit) = dataStore.edit { it[K.temp] = v.name }
    suspend fun setRealert(minutes: Int, max: Int) = dataStore.edit { it[K.realert] = minutes; it[K.maxAlerts] = max }
    suspend fun setSnooze(v: Int) = dataStore.edit { it[K.snooze] = v }
    suspend fun setOnboarded() = dataStore.edit { it[K.onboarded] = true }
    suspend fun setRemindersOnThisDevice(v: Boolean) = dataStore.edit { it[K.remindersHere] = v }
    suspend fun setAutoBackupFolder(uri: String?) = dataStore.edit { if (uri == null) it.remove(K.autoBackupFolder) else it[K.autoBackupFolder] = uri }
    suspend fun setAppLock(v: Boolean) = dataStore.edit { it[K.appLock] = v }
    suspend fun setLockScreenShowsNames(v: Boolean) = dataStore.edit { it[K.lockNames] = v }
    suspend fun setWidgetHideNames(v: Boolean) = dataStore.edit { it[K.widgetHideNames] = v }
    suspend fun setWidgetTakeButton(v: Boolean) = dataStore.edit { it[K.widgetTakeButton] = v }

    /** v0.7: mute/unmute one person on this device (device-local). */
    suspend fun setRingMuted(personId: String, muted: Boolean) = dataStore.edit {
        val cur = it[K.ringMutedPeople] ?: emptySet()
        it[K.ringMutedPeople] = if (muted) cur + personId else cur - personId
    }
    /** CloneGuard CLONE: a copied install starts ringing for everyone again. */
    suspend fun clearRingMuted() = dataStore.edit { it.remove(K.ringMutedPeople) }
    suspend fun setViewFilter(v: String) = dataStore.edit { it[K.viewFilter] = v }
    suspend fun setPersonPromptDone(v: Boolean = true) = dataStore.edit { it[K.personPromptDone] = v }
    suspend fun addKnownPeople(ids: Set<String>) = dataStore.edit { it[K.knownPeople] = (it[K.knownPeople] ?: emptySet()) + ids }

    /** Learns [ids] silently and marks the baseline as taken, in one write (both or neither). */
    suspend fun learnBaseline(ids: Set<String>) = dataStore.edit {
        it[K.knownPeople] = (it[K.knownPeople] ?: emptySet()) + ids
        it[K.knownPeopleBaseline] = true
    }
    suspend fun setFilterHintShown() = dataStore.edit { it[K.filterHintShown] = true }

    /** For a cloned install only (see sync/CloneGuard): this phone must not share another phone's sync identity. */
    suspend fun resetDeviceId(): String {
        val id = Uuid.random().toString()
        dataStore.edit { it[K.deviceId] = id }
        return id
    }

    /** Anything that changes the channel's sound must bump the revision: channel sound is immutable. */
    suspend fun setSound(style: ReminderStyle, uri: String?, vibrate: Boolean) = dataStore.edit {
        it[K.style] = style.name
        if (uri == null) it.remove(K.sound) else it[K.sound] = uri
        it[K.vibrate] = vibrate
        it[K.channelRev] = (it[K.channelRev] ?: 1) + 1
    }
}
