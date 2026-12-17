package com.hazzatur.dosis.desktop

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toOkioPath
import java.nio.file.Path

/**
 * Desktop-only settings. [notificationNames] is off by default (privacy). "Start at login" is not here: the autostart
 * file itself is the setting (see Autostart).
 */
data class DesktopSettings(val notificationNames: Boolean = false)

/**
 * The desktop's settings live in the SAME Preferences DataStore as [com.hazzatur.dosis.data.SettingsStore] (one
 * instance per file, opened once in [openSettingsDataStore]); these keys are simply not known to the other platforms.
 */
class DesktopPrefs(private val store: DataStore<Preferences>) {
    private object K {
        val names = booleanPreferencesKey("desktop_notification_names")
    }

    val flow: Flow<DesktopSettings> = store.data.map {
        DesktopSettings(notificationNames = it[K.names] ?: false)
    }

    suspend fun current(): DesktopSettings = flow.first()

    suspend fun setNotificationNames(v: Boolean) {
        store.edit { it[K.names] = v }
    }
}

/** THE one DataStore on `$data/settings.preferences_pb` for this process (single-instance lock already held). */
fun openSettingsDataStore(file: Path): DataStore<Preferences> {
    PrivateFiles.dir(file.parent)
    return PreferenceDataStoreFactory.createWithPath(
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        produceFile = { file.toAbsolutePath().toOkioPath() },
    )
}
