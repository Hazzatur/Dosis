package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncPayloadTooLargeException
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import com.hazzatur.dosis.shared.sync.SyncUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.UnknownServiceException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** What Settings shows. Codes only: never payloads, URLs with secrets, or exception messages. */
enum class SyncState { OFF, IDLE, SYNCING, OK, OFFLINE, AUTH_FAILED, NEEDS_LOCAL_NETWORK, ERROR }

data class SyncStatus(
    val state: SyncState = SyncState.OFF,
    val lastSuccessAt: Long? = null,
    val lastAttemptAt: Long? = null,
    /** A short machine code ("unauthorized", "timeout", "redirect", …), never a message. */
    val errorCode: String? = null,
    /** Host of the configured server (shown in Settings), null when off. */
    val serverHost: String? = null,
) {
    val configured: Boolean get() = state != SyncState.OFF
}

/** Why a sync run was requested; decides which back-off rules apply. */
enum class SyncReason { LOCAL, APP_OPEN, RINGING, PERIODIC, WORKER, USER }

/** Pure decisions of the sync client (unit-tested; no Android classes). */
object SyncPolicy {
    const val APP_OPEN_AFTER_MS = 5 * 60_000L
    /** "Reminders on this device = off" is honoured only while the last good sync is this recent. */
    const val STALE_AFTER_MS = 24 * 60 * 60_000L
    private const val BACKOFF_BASE_MS = 30_000L
    private const val BACKOFF_MAX_MS = 30 * 60_000L

    data class Failure(val state: SyncState, val code: String, val rateLimitedForMs: Long? = null)

    /** Maps anything thrown by a sync run to a status. [retryAfterMs] comes from the backend (429). */
    fun classify(e: Throwable, retryAfterMs: Long?): Failure = when (e) {
        is SyncAuthException -> Failure(SyncState.AUTH_FAILED, "unauthorized")
        // TLS / cleartext problems stay OFFLINE (same retry and back-off); only the code (= message) differs.
        is SyncUnavailableException -> when {
            retryAfterMs != null -> Failure(SyncState.OFFLINE, "rate_limited", retryAfterMs)
            else -> Failure(SyncState.OFFLINE, networkCause(e) ?: "unavailable")
        }
        is TimeoutCancellationException, is RunTimeoutException -> Failure(SyncState.OFFLINE, "timeout")
        is SyncRequestException -> Failure(SyncState.ERROR, sanitizeCode(e.code))
        is SyncPayloadTooLargeException -> Failure(SyncState.ERROR, "body_too_large")
        is TokenUnreadableException -> Failure(SyncState.AUTH_FAILED, "token_unreadable")
        else -> Failure(SyncState.ERROR, "internal")
    }

    /**
     * "tls" when the cause chain holds a certificate / handshake failure (this phone doesn't trust the
     * server's certificate), "cleartext" when the network security config refused plain http, else null.
     * Looks only at exception types (and, for cleartext, OkHttp's fixed "CLEARTEXT" marker), never logs.
     */
    internal fun networkCause(e: Throwable): String? {
        var c: Throwable? = e
        val seen = HashSet<Throwable>()
        while (c != null && seen.add(c) && seen.size <= 16) {
            when {
                c is SSLHandshakeException || c is SSLPeerUnverifiedException || c is CertPathValidatorException -> return "tls"
                c is UnknownServiceException && c.message?.contains("CLEARTEXT", ignoreCase = true) == true -> return "cleartext"
            }
            c = c.cause
        }
        return null
    }

    /** Keep only [a-z0-9_], at most 40 chars: server codes are stored and shown, never free text. */
    fun sanitizeCode(code: String): String =
        code.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(40).ifEmpty { "unknown" }

    /** Server version as shown in Settings: printable, short. */
    fun sanitizeVersion(v: String): String = v.filter { it in ' '..'~' }.take(24).ifBlank { "?" }

    /** Exponential back-off after [failCount] consecutive failures (1 → 30 s … capped at 30 min). */
    fun backoffMs(failCount: Int): Long {
        if (failCount <= 0) return 0
        val shift = (failCount - 1).coerceAtMost(10)
        return (BACKOFF_BASE_MS shl shift).coerceAtMost(BACKOFF_MAX_MS)
    }

    /**
     * Whether a run for [reason] may contact the server now.
     *  - USER ("Sync now", connect) always may.
     *  - RINGING and WORKER (which has its own WorkManager back-off) ignore the plain offline back-off,
     *    but respect a server's Retry-After.
     *  - LOCAL, APP_OPEN, PERIODIC respect both.
     */
    fun shouldAttempt(reason: SyncReason, now: Long, backoffUntil: Long, rateLimitedUntil: Long): Boolean = when (reason) {
        SyncReason.USER -> true
        SyncReason.RINGING, SyncReason.WORKER -> now >= rateLimitedUntil
        else -> now >= rateLimitedUntil && now >= backoffUntil
    }

    fun isAppOpenDue(now: Long, lastOkAt: Long?): Boolean = lastOkAt == null || now - lastOkAt > APP_OPEN_AFTER_MS || now < lastOkAt

    /** Android 17 (API 37) blocks LAN connections without ACCESS_LOCAL_NETWORK; they just time out. */
    fun needsLocalNetworkPermission(sdkInt: Int, host: String, granted: Boolean): Boolean =
        sdkInt >= 37 && !granted && SyncUrl.isLocalNetworkHost(host)

    /**
     * True when this phone may stay silent for doses (the user's "Reminders on this device" = off is
     * honoured): sync is configured, its token works, and it synced within [STALE_AFTER_MS]. In every
     * other case the phone rings, because it cannot know whether the dose was handled elsewhere.
     */
    fun connectedForReminders(configured: Boolean, authFailed: Boolean, lastOkAt: Long?, now: Long): Boolean =
        configured && !authFailed && lastOkAt != null && now - lastOkAt in 0 until STALE_AFTER_MS

    /** Warning shown before connecting, when this phone's data could get mixed with someone else's. */
    enum class SwitchWarning {
        /** Data on this phone was synced before with this same server and token. */
        SAME_SERVER_AGAIN,
        /** Data on this phone came from another server, another token, or another phone. */
        OTHER_SOURCE,
    }

    fun switchWarning(hasExchangedData: Boolean, previousKey: String?, newKey: String): SwitchWarning? = when {
        !hasExchangedData && previousKey == null -> null
        previousKey == newKey -> SwitchWarning.SAME_SERVER_AGAIN
        else -> SwitchWarning.OTHER_SOURCE
    }

    /** Status shown for stored values; [busy] = a run is in progress right now. */
    fun statusOf(snapshot: SyncPrefs.Snapshot, busy: Boolean): SyncStatus {
        if (!snapshot.configured) return SyncStatus(SyncState.OFF)
        val stored = when {
            snapshot.authFailed -> SyncState.AUTH_FAILED
            else -> snapshot.state?.let { runCatching { SyncState.valueOf(it) }.getOrNull() } ?: SyncState.IDLE
        }
        return SyncStatus(
            state = if (busy && stored != SyncState.AUTH_FAILED) SyncState.SYNCING else stored,
            lastSuccessAt = snapshot.lastOkAt,
            lastAttemptAt = snapshot.lastAttemptAt,
            errorCode = snapshot.error,
            serverHost = snapshot.url?.let(SyncUrl::hostOf),
        )
    }

    /** Backend key ("server:<url>#<hash8>") for a URL/token pair: decides cursor storage. */
    fun backendKey(url: String, token: String): String = HttpSyncBackend.create(url, token).key
}

/** A whole sync run took longer than its time limit. */
class RunTimeoutException : Exception("sync run timed out")

/** The stored token could not be decrypted (Keystore glitch, restored/cloned data): re-enter it. */
class TokenUnreadableException : Exception("token unreadable")

/**
 * Debounce with coalescing: the first [trigger] starts a [delayMs] window; every trigger inside it is
 * folded into one [action]. A trigger while [action] runs schedules exactly one more run afterwards.
 * Runs never overlap and nothing is dropped.
 */
class Coalescer(scope: CoroutineScope, private val delayMs: Long, private val action: suspend () -> Unit) {
    private val signals = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (s in signals) {
                delay(delayMs)
                signals.tryReceive() // fold triggers that arrived during the window
                runCatching { action() }
            }
        }
    }

    fun trigger() {
        signals.trySend(Unit)
    }
}
