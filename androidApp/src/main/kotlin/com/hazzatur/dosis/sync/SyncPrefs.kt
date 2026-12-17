package com.hazzatur.dosis.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hazzatur.dosis.shared.sync.SyncStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The ONE DataStore instance for "sync" (files/datastore/sync.preferences_pb) in this process.
 * DataStore forbids two instances on one file, so everything (controller, clone guard, UI) goes
 * through [SyncPrefs.get]. The file is excluded from device-transfer (data_extraction_rules.xml).
 *
 * Holds: server URL, the token ENCRYPTED with [TokenCipher] (base64 of iv‖ciphertext), the status as
 * codes (never messages or payloads), back-off times, the previous backend key (account-switch
 * warning), and the engine's cursor/epoch per backend key.
 * v0.7: the one-time full re-pull flag (plan §4.4) and whether this server accepted / refused `person` records (§4.6).
 */
private val Context.syncDataStore: DataStore<Preferences> by preferencesDataStore(name = "sync")

class SyncPrefs internal constructor(private val ds: DataStore<Preferences>) : SyncStateStore {

    data class Snapshot(
        val url: String? = null,
        val tokenEnc: String? = null,
        val backendKey: String? = null,
        val authFailed: Boolean = false,
        val lastOkAt: Long? = null,
        val lastAttemptAt: Long? = null,
        val state: String? = null,
        val error: String? = null,
        val backoffUntil: Long = 0,
        val rateLimitedUntil: Long = 0,
        val failCount: Int = 0,
        val previousKey: String? = null,
        val serverVersion: String? = null,
        /** Any cursor/epoch stored (the engine has talked to some backend). */
        val hasCursorOrEpoch: Boolean = false,
        /** v0.7: one sync run completed after the upgrade (the full re-pull of plan §4.4 is done). Starts false. */
        val fullPullV7Done: Boolean = false,
        /** v0.7: this server accepted a `person` record (it stores people: "Add person" is allowed, §4.6). */
        val peopleAccepted: Boolean = false,
        /** v0.7: the last run had `person` records refused as `unknown_table` (a v0.6 server). */
        val peopleRefused: Boolean = false,
    ) {
        val configured: Boolean get() = !url.isNullOrEmpty() && !tokenEnc.isNullOrEmpty()
    }

    private object K {
        val url = stringPreferencesKey("url")
        val token = stringPreferencesKey("token_enc")
        val key = stringPreferencesKey("backend_key")
        val authFailed = booleanPreferencesKey("auth_failed")
        val lastOk = longPreferencesKey("last_ok_at")
        val lastAttempt = longPreferencesKey("last_attempt_at")
        val state = stringPreferencesKey("state")
        val error = stringPreferencesKey("error")
        val backoffUntil = longPreferencesKey("backoff_until")
        val rateLimitedUntil = longPreferencesKey("rate_limited_until")
        val failCount = intPreferencesKey("fail_count")
        val previousKey = stringPreferencesKey("previous_key")
        val serverVersion = stringPreferencesKey("server_version")
        val fullPullV7Done = booleanPreferencesKey("full_pull_v7_done")
        val peopleAccepted = booleanPreferencesKey("people_accepted")
        val peopleRefused = booleanPreferencesKey("people_refused")
        const val CURSOR = "cursor:"
        const val EPOCH = "epoch:"
        fun cursor(k: String) = stringPreferencesKey(CURSOR + k)
        fun epoch(k: String) = stringPreferencesKey(EPOCH + k)
    }

    val data: Flow<Snapshot> = ds.data.catch { emit(emptyPreferences()) }.map { it.toSnapshot() }

    suspend fun snapshot(): Snapshot = data.first()

    private fun Preferences.toSnapshot() = Snapshot(
        url = this[K.url],
        tokenEnc = this[K.token],
        backendKey = this[K.key],
        authFailed = this[K.authFailed] ?: false,
        lastOkAt = this[K.lastOk],
        lastAttemptAt = this[K.lastAttempt],
        state = this[K.state],
        error = this[K.error],
        backoffUntil = this[K.backoffUntil] ?: 0,
        rateLimitedUntil = this[K.rateLimitedUntil] ?: 0,
        failCount = this[K.failCount] ?: 0,
        previousKey = this[K.previousKey],
        serverVersion = this[K.serverVersion],
        hasCursorOrEpoch = asMap().keys.any { it.name.startsWith(K.CURSOR) || it.name.startsWith(K.EPOCH) },
        fullPullV7Done = this[K.fullPullV7Done] ?: false,
        peopleAccepted = this[K.peopleAccepted] ?: false,
        peopleRefused = this[K.peopleRefused] ?: false,
    )

    /** True if this file holds anything that ties the install to a sync server (used by [CloneGuard]). */
    suspend fun hasSyncState(): Boolean = snapshot().let { it.configured || it.url != null || it.tokenEnc != null || it.hasCursorOrEpoch || it.backendKey != null }

    /** A (re)connect: new server/token, status reset, auth flag cleared. Cursors of the key are kept. */
    suspend fun saveConnection(url: String, tokenEnc: String, backendKey: String, serverVersion: String?) = ds.edit {
        it[K.url] = url
        it[K.token] = tokenEnc
        it[K.key] = backendKey
        it[K.authFailed] = false
        it.remove(K.state); it.remove(K.error)
        it.remove(K.backoffUntil); it.remove(K.rateLimitedUntil); it.remove(K.failCount)
        it.remove(K.lastOk); it.remove(K.lastAttempt)
        if (serverVersion != null) it[K.serverVersion] = serverVersion.take(40) else it.remove(K.serverVersion)
        // Another server (or the same one again): what it does with people is learned anew.
        it.remove(K.peopleAccepted); it.remove(K.peopleRefused)
    }

    /** v0.7: the people tables of a successful run (plan §4.6); see PeopleServerRules.afterRun. */
    suspend fun recordPeopleTables(accepted: Boolean, refused: Boolean) = ds.edit {
        if (accepted) it[K.peopleAccepted] = true else it.remove(K.peopleAccepted)
        if (refused) it[K.peopleRefused] = true else it.remove(K.peopleRefused)
    }

    /** v0.7: the version `/info` reported at the last "Add person" check (codes only, ≤ 40 chars). */
    suspend fun setServerVersion(version: String) = ds.edit { it[K.serverVersion] = version.take(40) }

    suspend fun recordAttempt(at: Long) = ds.edit { it[K.lastAttempt] = at }

    suspend fun recordSuccess(at: Long) = ds.edit {
        it[K.lastOk] = at
        it[K.state] = SyncState.OK.name
        it.remove(K.error)
        it.remove(K.backoffUntil); it.remove(K.rateLimitedUntil); it.remove(K.failCount)
    }

    /** A failed run: [state]/[code] are shown, back-off times decide when automatic runs may try again. */
    suspend fun recordFailure(state: SyncState, code: String, backoffUntil: Long, rateLimitedUntil: Long, failCount: Int) = ds.edit {
        it[K.state] = state.name
        it[K.error] = code
        it[K.backoffUntil] = backoffUntil
        if (rateLimitedUntil > 0) it[K.rateLimitedUntil] = rateLimitedUntil
        it[K.failCount] = failCount
        if (state == SyncState.AUTH_FAILED) it[K.authFailed] = true
    }

    /** Status without counting as a failure (e.g. waiting for the local-network permission). */
    suspend fun setState(state: SyncState, code: String?) = ds.edit {
        it[K.state] = state.name
        if (code == null) it.remove(K.error) else it[K.error] = code
    }

    /**
     * Forget the server: URL, token, status and every cursor/epoch. The backend key is remembered as
     * [Snapshot.previousKey] so reconnecting with other data can warn the user.
     */
    suspend fun disconnect() = ds.edit { p ->
        val key = p[K.key]
        p.clearAll()
        if (key != null) p[K.previousKey] = key
    }

    /** Clone guard: drop everything, including the previous key (it belongs to another phone). */
    suspend fun wipeAll() = ds.edit { it.clear() }

    private fun MutablePreferences.clearAll() {
        val keep = this[K.previousKey]
        clear()
        if (keep != null) this[K.previousKey] = keep
    }

    // ---- SyncStateStore (engine cursors) ----
    override suspend fun cursor(backendKey: String): String? = ds.data.first()[K.cursor(backendKey)]
    override suspend fun setCursor(backendKey: String, cursor: String?) {
        ds.edit { if (cursor == null) it.remove(K.cursor(backendKey)) else it[K.cursor(backendKey)] = cursor }
    }
    override suspend fun epoch(backendKey: String): String? = ds.data.first()[K.epoch(backendKey)]
    override suspend fun setEpoch(backendKey: String, epoch: String?) {
        ds.edit { if (epoch == null) it.remove(K.epoch(backendKey)) else it[K.epoch(backendKey)] = epoch }
    }

    /**
     * v0.7 (D's request R2): persisted, starts false on every install (fresh ones too: one extra pull from the start is
     * harmless). Cleared with the rest on disconnect / clone, so a reconnect pulls everything once again (its cursor is
     * gone anyway). The naming prompt reads it through `PeopleSync.fullPullV7Done`.
     */
    override suspend fun fullPullV7Done(): Boolean = ds.data.first()[K.fullPullV7Done] ?: false
    override suspend fun setFullPullV7Done(done: Boolean) {
        ds.edit { it[K.fullPullV7Done] = done }
    }

    companion object {
        @Volatile private var instance: SyncPrefs? = null

        fun get(context: Context): SyncPrefs = instance ?: synchronized(this) {
            instance ?: SyncPrefs(context.applicationContext.syncDataStore).also { instance = it }
        }
    }
}
