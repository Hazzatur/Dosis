package com.hazzatur.dosis.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Where [CommonSyncController] keeps its state on desktop and web: ONE opaque JSON text (server URL, the token in
 * plain text, status codes, back-off times, cursor/epoch per backend, clock skew, the clone-guard fingerprint).
 * Android does not use it (it keeps SyncPrefs + TokenCipher).
 *
 * Implementations (owned by the platform):
 *  - desktop: a file in the data dir created with mode 0600, replaced atomically (write temp 0600 + rename);
 *  - web: one localStorage key (NOT Room: no schema change in v0.5).
 * [read] returns null when nothing was saved; [write] with null deletes it. Both may throw; the controller copes.
 * The text holds the token: never log it, never put it in a backup or export.
 */
interface SyncStateStore {
    suspend fun read(): String?
    suspend fun write(text: String?)
}

/** In memory (tests, or a platform that can't persist). */
class InMemorySyncStateStore(var text: String? = null) : SyncStateStore {
    var writes = 0
        private set

    override suspend fun read(): String? = text

    override suspend fun write(text: String?) {
        writes++
        this.text = text
    }
}

/** Decoded content of a [SyncStateStore] (field names mirror Android's SyncPrefs). */
internal data class SyncSnapshot(
    val url: String? = null,
    val token: String? = null,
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
    val cursors: Map<String, String> = emptyMap(),
    val epochs: Map<String, String> = emptyMap(),
    /** serverTime − local time at the last good exchange; null = unknown. */
    val clockSkewMs: Long? = null,
    /** Clone-guard fingerprint of the machine/profile this state belongs to (see DeviceIdentity). */
    val fingerprint: String? = null,
    /** v0.7: one sync run completed after the upgrade (plan §4.4 full re-pull done). Absent = false. */
    val fullPullV7Done: Boolean = false,
    /** v0.7: this server accepted a `person` record (plan §4.6). */
    val peopleAccepted: Boolean = false,
    /** v0.7: the last run had `person` records refused as `unknown_table` (a v0.6 server). */
    val peopleRefused: Boolean = false,
) {
    val configured: Boolean get() = !url.isNullOrEmpty() && !token.isNullOrEmpty()

    /** Anything that ties this install to a sync server (clone guard). */
    val hasSyncState: Boolean
        get() = configured || url != null || token != null || backendKey != null || cursors.isNotEmpty() || epochs.isNotEmpty()

    fun encode(): String = buildJsonObject {
        put("v", 1)
        put("url", url)
        put("token", token)
        put("backendKey", backendKey)
        put("authFailed", authFailed)
        put("lastOkAt", lastOkAt)
        put("lastAttemptAt", lastAttemptAt)
        put("state", state)
        put("error", error)
        put("backoffUntil", backoffUntil)
        put("rateLimitedUntil", rateLimitedUntil)
        put("failCount", failCount)
        put("previousKey", previousKey)
        put("serverVersion", serverVersion)
        put("cursors", JsonObject(cursors.mapValues { JsonPrimitive(it.value) }))
        put("epochs", JsonObject(epochs.mapValues { JsonPrimitive(it.value) }))
        put("clockSkewMs", clockSkewMs)
        put("fingerprint", fingerprint)
        put("fullPullV7Done", fullPullV7Done)
        put("peopleAccepted", peopleAccepted)
        put("peopleRefused", peopleRefused)
    }.toString()

    companion object {
        /** Unreadable or missing text = nothing stored (the user connects again; reminders are unaffected). */
        fun decode(text: String?): SyncSnapshot {
            if (text.isNullOrBlank()) return SyncSnapshot()
            val o = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (_: Exception) {
                return SyncSnapshot()
            }
            fun str(k: String): String? = o.prim(k)?.contentOrNull
            fun long(k: String): Long? = o.prim(k)?.longOrNull
            fun map(k: String): Map<String, String> = try {
                (o[k] as? JsonObject)?.mapNotNull { (key, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { key to it } }?.toMap() ?: emptyMap()
            } catch (_: Exception) {
                emptyMap()
            }
            return SyncSnapshot(
                url = str("url"),
                token = str("token"),
                backendKey = str("backendKey"),
                authFailed = o.prim("authFailed")?.booleanOrNull ?: false,
                lastOkAt = long("lastOkAt"),
                lastAttemptAt = long("lastAttemptAt"),
                state = str("state"),
                error = str("error"),
                backoffUntil = long("backoffUntil") ?: 0,
                rateLimitedUntil = long("rateLimitedUntil") ?: 0,
                failCount = o.prim("failCount")?.intOrNull ?: 0,
                previousKey = str("previousKey"),
                serverVersion = str("serverVersion"),
                cursors = map("cursors"),
                epochs = map("epochs"),
                clockSkewMs = long("clockSkewMs"),
                fingerprint = str("fingerprint"),
                fullPullV7Done = o.prim("fullPullV7Done")?.booleanOrNull ?: false,
                peopleAccepted = o.prim("peopleAccepted")?.booleanOrNull ?: false,
                peopleRefused = o.prim("peopleRefused")?.booleanOrNull ?: false,
            )
        }

        private fun JsonObject.prim(k: String): JsonPrimitive? = (this[k] as? JsonElement)?.takeIf { it !is JsonNull }?.let {
            try {
                it.jsonPrimitive
            } catch (_: Exception) {
                null
            }
        }
    }
}
