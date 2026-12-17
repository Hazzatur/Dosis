package com.hazzatur.dosis.web

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The web app's ONE settings store: a `DataStore<Preferences>` kept in localStorage under [KEY] (one JSON object,
 * typed values; longs as strings). The shared `SettingsStore` sits on top, with the same keys as Android.
 * Single tab (Web Lock), so there is no cross-tab merging. Not the database: settings survive a broken database.
 */
object WebSettingsDataStore : DataStore<Preferences> {
    const val KEY = "dosis.settings"

    private val mutex = Mutex()
    private val state = MutableStateFlow(load())

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = mutex.withLock {
        val next = transform(state.value)
        if (next != state.value) {
            if (!localStorageSet(KEY, encode(next))) logCode("settings_write_failed")
            state.value = next
        }
        next
    }

    private fun load(): Preferences = runCatching { localStorageGet(KEY)?.let(::decode) }
        .onFailure { logError("settings_read_failed", it) }
        .getOrNull() ?: mutablePreferencesOf()

    internal fun encode(p: Preferences): String = JsonObject(
        p.asMap().entries.associate { (k, v) ->
            k.name to when (v) {
                is Boolean -> JsonArray(listOf(JsonPrimitive("b"), JsonPrimitive(v)))
                is Int -> JsonArray(listOf(JsonPrimitive("i"), JsonPrimitive(v)))
                is Long -> JsonArray(listOf(JsonPrimitive("l"), JsonPrimitive(v.toString())))
                is Float -> JsonArray(listOf(JsonPrimitive("f"), JsonPrimitive(v)))
                is Double -> JsonArray(listOf(JsonPrimitive("d"), JsonPrimitive(v)))
                is String -> JsonArray(listOf(JsonPrimitive("s"), JsonPrimitive(v)))
                is Set<*> -> JsonArray(listOf(JsonPrimitive("S"), JsonArray(v.map { JsonPrimitive(it.toString()) })))
                else -> JsonArray(listOf(JsonPrimitive("s"), JsonPrimitive(v.toString())))
            }
        },
    ).toString()

    internal fun decode(text: String): Preferences {
        val out: MutablePreferences = mutablePreferencesOf()
        for ((name, el) in Json.parseToJsonElement(text).jsonObject) {
            val arr = el.jsonArray
            val type = arr[0].jsonPrimitive.content
            val v = arr[1]
            runCatching {
                when (type) {
                    "b" -> out[booleanPreferencesKey(name)] = v.jsonPrimitive.content.toBooleanStrict()
                    "i" -> out[intPreferencesKey(name)] = v.jsonPrimitive.content.toInt()
                    "l" -> out[longPreferencesKey(name)] = v.jsonPrimitive.content.toLong()
                    "f" -> out[floatPreferencesKey(name)] = v.jsonPrimitive.content.toFloat()
                    "d" -> out[doublePreferencesKey(name)] = v.jsonPrimitive.content.toDouble()
                    "s" -> out[stringPreferencesKey(name)] = v.jsonPrimitive.content
                    "S" -> out[stringSetPreferencesKey(name)] = v.jsonArray.map { it.jsonPrimitive.content }.toSet()
                }
            }
        }
        return out.toPreferences()
    }
}

/** Web-only flags (first-run card, backup nudge, undo target). Plain localStorage keys under "dosis.web.". */
object WebPrefs {
    private const val ACK = "dosis.web.dataAcknowledgedAt"
    private const val LAST_BACKUP = "dosis.web.lastBackupAt"
    private const val NUDGE_LATER = "dosis.web.backupNudgeLaterAt"

    var acknowledgedAt: Long?
        get() = localStorageGet(ACK)?.toLongOrNull()
        set(v) = putLong(ACK, v)

    var lastBackupAt: Long?
        get() = localStorageGet(LAST_BACKUP)?.toLongOrNull()
        set(v) = putLong(LAST_BACKUP, v)

    var nudgeLaterAt: Long?
        get() = localStorageGet(NUDGE_LATER)?.toLongOrNull()
        set(v) = putLong(NUDGE_LATER, v)

    private fun putLong(key: String, v: Long?) {
        if (v == null) localStorageRemove(key) else localStorageSet(key, v.toString())
    }

    const val NUDGE_AFTER_MS = 7L * 24 * 60 * 60_000

    /** Backup nudge: 7 days after the last export (or the first-run acknowledgement), and 7 days after "Later". */
    fun backupNudgeDue(now: Long): Boolean {
        val since = listOfNotNull(lastBackupAt, acknowledgedAt, nudgeLaterAt).maxOrNull() ?: return false
        return now - since >= NUDGE_AFTER_MS
    }
}
