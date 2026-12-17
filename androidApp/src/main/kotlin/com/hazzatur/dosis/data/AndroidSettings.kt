package com.hazzatur.dosis.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

// The ONLY DataStore on files/datastore/settings.preferences_pb (same name and keys as v0.4). SettingsStore lives
// in :ui (commonMain) and gets this instance; a second instance on the same file would throw on its first read.
private val Context.dataStore by preferencesDataStore(name = "settings")

/** The app's settings DataStore (one per process). */
val Context.settingsDataStore: DataStore<Preferences> get() = applicationContext.dataStore
