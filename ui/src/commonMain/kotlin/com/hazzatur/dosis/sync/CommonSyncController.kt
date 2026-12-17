package com.hazzatur.dosis.sync

import androidx.compose.runtime.Composable
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncSwitchWarning
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.DeviceIdentity
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncBackend
import com.hazzatur.dosis.shared.sync.SyncEngine
import com.hazzatur.dosis.shared.sync.SyncPayloadTooLargeException
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import com.hazzatur.dosis.shared.sync.SyncUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.uuid.Uuid
import com.hazzatur.dosis.shared.sync.SyncStateStore as EngineStateStore

/**
 * Platform part of error classification: "tls" when the cause chain shows a certificate / handshake failure,
 * "cleartext" when plain http was refused by the platform, else "unavailable". Looks at exception TYPES only
 * (jvm/android) — never logs or returns a message. Web: fetch hides the reason, always "unavailable".
 */
expect fun classifyError(t: Throwable): String

/** Why a run was requested; decides which back-off rules apply (same as Android's SyncRunReason). */
enum class SyncRunReason { LOCAL, APP_OPEN, RINGING, PERIODIC, USER }

/** Timings; tests shrink them. Defaults are the v0.5 plan's. */
data class SyncTiming(
    /** Local changes are pushed this long after the last one (web dose writes: 0 with pushImmediately). */
    val debounceMs: Long = 5_000,
    /** A good sync older than this is refreshed by the periodic loop. */
    val periodicMs: Long = 15 * 60_000L,
    /** The periodic loop looks at the wall clock this often (survives suspend: monotonic delays stop then). */
    val tickMs: Long = 60_000,
    val ringingEveryMs: Long = 20_000,
    val ringingMaxMs: Long = 3 * 60_000L,
    /** onResume syncs when the last good sync is older than this. */
    val resumeAfterMs: Long = 5 * 60_000L,
    val runTimeoutMs: Long = 5 * 60_000L,
    val testTimeoutMs: Long = 40_000,
)

/** Pure decisions (copies of Android's SyncPolicy where they apply; unit-tested). */
object CommonSyncRules {
    private const val BACKOFF_BASE_MS = 30_000L
    private const val BACKOFF_MAX_MS = 30 * 60_000L

    /** The clock-skew banner shows above this. */
    const val SKEW_WARN_MS: Long = 5 * 60_000L

    /** The staleness line shows when the last good sync is older than this. */
    const val STALE_LINE_AFTER_MS: Long = 15 * 60_000L

    data class Failure(val state: SyncUiState, val code: String, val rateLimitedForMs: Long? = null)

    fun classify(e: Throwable, retryAfterMs: Long?): Failure = when (e) {
        is SyncAuthException -> Failure(SyncUiState.AUTH_FAILED, "unauthorized")
        is SyncUnavailableException -> when {
            retryAfterMs != null -> Failure(SyncUiState.OFFLINE, "rate_limited", retryAfterMs)
            else -> Failure(SyncUiState.OFFLINE, safeNetworkCode(e))
        }
        is TimeoutCancellationException, is SyncRunTimeoutException -> Failure(SyncUiState.OFFLINE, "timeout")
        is SyncRequestException -> Failure(SyncUiState.ERROR, sanitizeCode(e.code))
        is SyncPayloadTooLargeException -> Failure(SyncUiState.ERROR, "body_too_large")
        else -> Failure(SyncUiState.ERROR, "internal")
    }

    private fun safeNetworkCode(e: Throwable): String = try {
        classifyError(e).let { if (it == "tls" || it == "cleartext") it else "unavailable" }
    } catch (_: Throwable) {
        "unavailable"
    }

    fun sanitizeCode(code: String): String =
        code.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(40).ifEmpty { "unknown" }

    fun sanitizeVersion(v: String): String = v.filter { it in ' '..'~' }.take(24).ifBlank { "?" }

    /** 1 → 30 s, doubling, capped at 30 min. */
    fun backoffMs(failCount: Int): Long {
        if (failCount <= 0) return 0
        val shift = (failCount - 1).coerceAtMost(10)
        return (BACKOFF_BASE_MS shl shift).coerceAtMost(BACKOFF_MAX_MS)
    }

    /** USER always; RINGING ignores the offline back-off but respects Retry-After; the rest respect both. */
    fun shouldAttempt(reason: SyncRunReason, now: Long, backoffUntil: Long, rateLimitedUntil: Long): Boolean = when (reason) {
        SyncRunReason.USER -> true
        SyncRunReason.RINGING -> now >= rateLimitedUntil
        else -> now >= rateLimitedUntil && now >= backoffUntil
    }

    /** True when [lastOkAt] is older than [afterMs], missing, or in the future (clock moved back). */
    fun isDue(now: Long, lastOkAt: Long?, afterMs: Long): Boolean = lastOkAt == null || now - lastOkAt >= afterMs || now < lastOkAt

    fun switchWarning(hasExchangedData: Boolean, previousKey: String?, newKey: String): SyncSwitchWarning? = when {
        !hasExchangedData && previousKey == null -> null
        previousKey == newKey -> SyncSwitchWarning.SAME_SERVER_AGAIN
        else -> SyncSwitchWarning.OTHER_SOURCE
    }

    fun cleanToken(input: String): String? = input.trim().takeIf { it.isNotEmpty() && it.length <= 512 && it.none(Char::isWhitespace) }

    fun backendKey(url: String, token: String): String = HttpSyncBackend.create(url, token).key

    /** Minutes shown in the skew banner, or null when there is nothing to show. */
    fun skewMinutes(skewMs: Long?): Int? {
        if (skewMs == null) return null
        val abs = if (skewMs < 0) -skewMs else skewMs
        if (abs <= SKEW_WARN_MS) return null
        return ((abs + 30_000) / 60_000).toInt()
    }

    /** The staleness line: connected, last good sync known and older than 15 minutes. */
    fun isStale(status: SyncUiStatus, now: Long): Boolean {
        val last = status.lastSuccessAt ?: return false
        return status.configured && now - last > STALE_LINE_AFTER_MS
    }

    internal fun statusOf(s: SyncSnapshot?, busy: Boolean): SyncUiStatus {
        if (s == null || !s.configured) return SyncUiStatus(SyncUiState.OFF)
        val stored = when {
            s.authFailed -> SyncUiState.AUTH_FAILED
            else -> s.state?.let { st -> SyncUiState.entries.firstOrNull { it.name == st } } ?: SyncUiState.IDLE
        }
        return SyncUiStatus(
            state = if (busy && stored != SyncUiState.AUTH_FAILED) SyncUiState.SYNCING else stored,
            lastSuccessAt = s.lastOkAt,
            lastAttemptAt = s.lastAttemptAt,
            errorCode = s.error,
            serverHost = s.url?.let(SyncUrl::hostOf),
        )
    }
}

/** A whole sync run took longer than its time limit. */
class SyncRunTimeoutException : Exception("sync run timed out")

/**
 * Sync for desktop and web, behind the same [SyncUi] seam as Android's SyncController (same rules: SyncPolicy's
 * back-off, auth-failed, rate-limit and tls/cleartext codes; https only, except localhost / 127.0.0.1 / 10.0.2.2 in
 * debug builds).
 *
 * When it syncs: on [start], every 15 min (wall clock), after local changes ([requestSoon], 5 s debounce, 0 with
 * [pushImmediately]), on [onResume], every 20 s for ≤ 3 min while [ReminderHost.ringing], and once before a
 * catch-up ([pullBeforeCatchUp]). Every run goes through ONE mutex around one `SyncEngine.syncOnce()`.
 *
 * Contract (as on Android): non-suspend methods return at once and NEVER throw; suspend ones never throw either
 * (except cancellation of the caller); nothing happens while no server is configured or the token failed. Logs:
 * none (codes are in [status]).
 *
 * @param repo built after this object (it takes `onLocalChange = { controller.requestSoon() }`): read lazily.
 * @param reminders the platform's engine, for reconcile after connect/disconnect and the ringing pull; read lazily.
 */
class CommonSyncController(
    private val store: SyncStateStore,
    private val settings: SettingsStore,
    private val repo: () -> DosisRepository,
    private val reminders: () -> ReminderHost?,
    private val scope: CoroutineScope,
    private val isDebug: Boolean,
    private val pushImmediately: Boolean = false,
    private val clock: Clock = Clock.System,
    private val backendFactory: (url: String, token: String) -> HttpSyncBackend = { u, t -> HttpSyncBackend.create(u, t, maxRateLimitRetries = 0) },
    private val timing: SyncTiming = SyncTiming(),
) : SyncUi, PeopleSync {
    private val runMutex = Mutex()
    private val storeMutex = Mutex()
    private val snap = MutableStateFlow<SyncSnapshot?>(null)
    private val busy = MutableStateFlow(false)
    private val unsentFlow = MutableStateFlow(false)
    private var current: Job? = null
    private var started = false
    private var ringingLoopActive = false
    private val signals = Channel<Unit>(Channel.CONFLATED)

    override val status: StateFlow<SyncUiStatus> =
        combine(snap, busy) { s, b -> CommonSyncRules.statusOf(s, b) }.stateIn(scope, SharingStarted.Eagerly, SyncUiStatus())

    /** serverTime − this device's time at the last good sync (ms), null when unknown or not connected. */
    val clockSkewMs: StateFlow<Long?> =
        snap.map { s -> s?.takeIf { it.configured }?.clockSkewMs }.stateIn(scope, SharingStarted.Eagerly, null)

    /** v0.7: the last run had `person` records refused (a v0.6 server, plan §4.6). */
    override val oldServer: StateFlow<Boolean> =
        snap.map { s -> s?.configured == true && s.peopleRefused }.stateIn(scope, SharingStarted.Eagerly, false)

    /** True while local changes are waiting to be sent (web "not sent yet" chip). False when not connected. */
    val unsent: StateFlow<Boolean> get() = unsentFlow

    init {
        launchSafely { load() }
        // Debounced local-change runs: the first trigger opens a window; triggers inside it fold into one run.
        launchSafely {
            for (s in signals) {
                if (timing.debounceMs > 0 && !pushImmediately) delay(timing.debounceMs)
                signals.tryReceive()
                runCatching { runOnce(SyncRunReason.LOCAL) }
            }
        }
    }

    private fun nowMs(): Long = clock.now().toEpochMilliseconds()

    // ---------------------------------------------------------------- state

    private suspend fun load(): SyncSnapshot = snap.value ?: storeMutex.withLock {
        snap.value ?: readStore().also { snap.value = it }
    }

    private suspend fun readStore(): SyncSnapshot = try {
        SyncSnapshot.decode(store.read())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SyncSnapshot()
    }

    /**
     * Updates the state. @return false when it could not be written: then the in-memory state is updated anyway
     * (status, cursors: retried with the next write), except with [strict] (a new server/token is not used unsaved).
     */
    private suspend fun edit(strict: Boolean = false, f: (SyncSnapshot) -> SyncSnapshot): Boolean = storeMutex.withLock {
        val next = f(snap.value ?: readStore())
        if (!strict) snap.value = next
        try {
            store.write(next.encode())
            snap.value = next
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private val engineState = object : EngineStateStore {
        override suspend fun cursor(backendKey: String): String? = load().cursors[backendKey]
        override suspend fun setCursor(backendKey: String, cursor: String?) {
            edit { s -> s.copy(cursors = if (cursor == null) s.cursors - backendKey else s.cursors + (backendKey to cursor)) }
        }
        override suspend fun epoch(backendKey: String): String? = load().epochs[backendKey]
        override suspend fun setEpoch(backendKey: String, epoch: String?) {
            edit { s -> s.copy(epochs = if (epoch == null) s.epochs - backendKey else s.epochs + (backendKey to epoch)) }
        }
        // v0.7 (D's request R2): persisted, starts false; cleared with the rest on disconnect / clone.
        override suspend fun fullPullV7Done(): Boolean = load().fullPullV7Done
        override suspend fun setFullPullV7Done(done: Boolean) {
            edit { it.copy(fullPullV7Done = done) }
        }
    }

    // ---------------------------------------------------------------- hooks for the platform (never throw)

    /** Sync on start, then keep it fresh (15 min, wall clock) and pull while ringing. Call once; later calls do nothing. */
    fun start() {
        if (started) return
        started = true
        launchSafely {
            val s = load()
            if (s.configured && !s.authFailed) runOnce(SyncRunReason.APP_OPEN)
            refreshUnsent()
            while (currentCoroutineContext().isActive) {
                delay(timing.tickMs)
                val t = load()
                if (t.configured && !t.authFailed && CommonSyncRules.isDue(nowMs(), t.lastOkAt, timing.periodicMs)) runOnce(SyncRunReason.PERIODIC)
            }
        }
        launchSafely {
            val ringing = reminders()?.ringing ?: return@launchSafely
            ringing.collect { on -> if (on) ringingPull(ringing) }
        }
    }

    /** A local user change happened (wire to DosisRepository's onLocalChange): push soon. */
    fun requestSoon() = launchSafely {
        val s = load()
        if (!s.configured || s.authFailed) return@launchSafely
        unsentFlow.value = true
        signals.trySend(Unit)
    }

    /** The window got focus / the tab became visible / the computer woke up: sync if the last good one is > 5 min old. */
    fun onResume() = launchSafely {
        val s = load()
        if (s.configured && !s.authFailed && CommonSyncRules.isDue(nowMs(), s.lastOkAt, timing.resumeAfterMs)) runOnce(SyncRunReason.APP_OPEN)
    }

    /**
     * Before ringing (or showing as due) a catch-up slot: one sync attempt, waited for at most [timeoutMs], so a dose
     * already logged on the phone is not rung again here. The run itself continues in the background after a timeout.
     * @return true when a sync completed OK in time; false otherwise (not connected, failed, timed out). Never throws.
     */
    suspend fun pullBeforeCatchUp(timeoutMs: Long = 20_000): Boolean = try {
        val s = load()
        if (!s.configured || s.authFailed) {
            false
        } else {
            val run = scope.async { runOnce(SyncRunReason.RINGING) }
            withTimeoutOrNull(timeoutMs) { run.await() } == SyncUiState.OK
        }
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
        false
    } catch (_: Throwable) {
        false
    }

    /** False only when sync is connected (fresh) AND "Reminders on this device" is off. Any error = true (ring). */
    suspend fun ringsOnThisDevice(): Boolean = try {
        settings.current().remindersOnThisDevice || !isConnected()
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
        true
    } catch (_: Throwable) {
        true
    }

    /** While ringing: sync now and every 20 s, at most 3 min, so a dose taken elsewhere silences this device. */
    private suspend fun ringingPull(ringing: StateFlow<Boolean>) {
        if (ringingLoopActive) return
        ringingLoopActive = true
        try {
            val s = load()
            if (!s.configured || s.authFailed) return
            val end = nowMs() + timing.ringingMaxMs
            while (ringing.value && nowMs() < end) {
                runOnce(SyncRunReason.RINGING)
                withTimeoutOrNull(timing.ringingEveryMs) { ringing.first { !it } }
            }
        } finally {
            ringingLoopActive = false
        }
    }

    override suspend fun isConnected(): Boolean = try {
        withTimeoutOrNull(2_000) {
            val s = load()
            SyncUi.connectedForReminders(s.configured, s.authFailed, s.lastOkAt, nowMs())
        } ?: false
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
        false
    } catch (_: Throwable) {
        false
    }

    // ---------------------------------------------------------------- runs

    /** One serialized run. Never throws (except cancellation of the caller). */
    suspend fun runOnce(reason: SyncRunReason): SyncUiState = try {
        runMutex.withLock { runLocked(reason) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        SyncUiState.ERROR
    }

    private suspend fun runLocked(reason: SyncRunReason): SyncUiState {
        val s = load()
        val url = s.url
        val token = s.token
        if (!s.configured || url == null || token == null) return SyncUiState.OFF
        if (s.authFailed) return SyncUiState.AUTH_FAILED
        val now = nowMs()
        if (!CommonSyncRules.shouldAttempt(reason, now, s.backoffUntil, s.rateLimitedUntil)) {
            return s.state?.let { st -> SyncUiState.entries.firstOrNull { it.name == st } } ?: SyncUiState.OFFLINE
        }
        // Never talk to a server whose address isn't allowed (https only; http only to test hosts in debug).
        if (SyncUrl.normalize(url, isDebug) !is SyncUrl.Result.Ok) {
            edit { it.copy(state = SyncUiState.ERROR.name, error = "cleartext") }
            return SyncUiState.ERROR
        }
        val backend = backendFactory(url, token)
        val probe = SkewProbe(backend, ::nowMs)
        busy.value = true
        edit { it.copy(lastAttemptAt = now) }
        val job = scope.async {
            try {
                withTimeout(timing.runTimeoutMs) { SyncEngine(repo(), probe, engineState).syncOnce() }
            } catch (e: TimeoutCancellationException) {
                throw SyncRunTimeoutException()
            }
        }
        current = job
        try {
            val result = job.await()
            val t = nowMs()
            edit {
                val (accepted, refused) = PeopleServerRules.afterRun(result.acceptedTables, result.rejectedTables, it.peopleAccepted, it.peopleRefused)
                it.copy(
                    lastOkAt = t, state = SyncUiState.OK.name, error = null, backoffUntil = 0, rateLimitedUntil = 0, failCount = 0,
                    clockSkewMs = probe.skewMs ?: it.clockSkewMs, peopleAccepted = accepted, peopleRefused = refused,
                )
            }
            refreshUnsent()
            return SyncUiState.OK
        } catch (e: Throwable) {
            if (e is CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    job.cancel()
                    throw e
                }
                return SyncUiState.IDLE // the run itself was cancelled (disconnect)
            }
            val f = CommonSyncRules.classify(e, backend.retryAfterMs)
            val fails = s.failCount + 1
            val t = nowMs()
            edit {
                it.copy(
                    state = f.state.name, error = f.code, backoffUntil = t + CommonSyncRules.backoffMs(fails),
                    rateLimitedUntil = f.rateLimitedForMs?.let { ms -> t + ms } ?: it.rateLimitedUntil,
                    failCount = fails, authFailed = it.authFailed || f.state == SyncUiState.AUTH_FAILED,
                )
            }
            return f.state
        } finally {
            current = null
            busy.value = false
        }
    }

    private suspend fun refreshUnsent() {
        unsentFlow.value = try {
            load().configured && repo().dirtyRecords(1).isNotEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            unsentFlow.value
        }
    }

    // ---------------------------------------------------------------- SyncUi (Settings)

    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult = try {
        when (val n = SyncUrl.normalize(urlInput, isDebug)) {
            is SyncUrl.Result.Invalid -> SyncTestResult.BadUrl(n.problem)
            is SyncUrl.Result.Ok -> {
                val token = CommonSyncRules.cleanToken(tokenInput)
                if (token == null) {
                    SyncTestResult.BadToken
                } else {
                    val backend = backendFactory(n.url, token)
                    try {
                        val t0 = nowMs()
                        val info = withTimeout(timing.testTimeoutMs) { backend.info() }
                        val t1 = nowMs()
                        if (info.protocol != 1) {
                            SyncTestResult.Failed(SyncUiState.ERROR, "unsupported_protocol")
                        } else {
                            SyncTestResult.Ok(n.url, n.host, CommonSyncRules.sanitizeVersion(info.version), info.serverTime - (t0 + t1) / 2)
                        }
                    } catch (e: TimeoutCancellationException) {
                        SyncTestResult.Failed(SyncUiState.OFFLINE, "timeout")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val f = CommonSyncRules.classify(e, backend.retryAfterMs)
                        SyncTestResult.Failed(f.state, f.code)
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        SyncTestResult.Failed(SyncUiState.ERROR, "internal")
    }

    override suspend fun preflight(url: String, token: String): SyncPreflight {
        val r = runCatching { repo() }.getOrNull()
        val meds = runCatching { r!!.db.medications().all().size }.getOrDefault(0)
        val logged = runCatching { r!!.db.doses().everything().count { !it.deleted && it.status != DoseStatus.PLANNED } }.getOrDefault(0)
        val exchanged = runCatching { r!!.hasExchangedData() }.getOrDefault(true)
        val previous = runCatching { load().previousKey }.getOrNull()
        val key = runCatching { CommonSyncRules.backendKey(url, CommonSyncRules.cleanToken(token) ?: token) }.getOrDefault("")
        return SyncPreflight(meds, logged, CommonSyncRules.switchWarning(exchanged, previous, key))
    }

    /**
     * Saves the server, sets "Reminders on this device" and runs the first sync. The pre-sync safety copy is the
     * caller's job (SyncSection). @return the state after the first run, or null when the token/URL is unusable or
     * could not be saved.
     */
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? {
        val token = CommonSyncRules.cleanToken(tokenInput) ?: return null
        val n = SyncUrl.normalize(url, isDebug) as? SyncUrl.Result.Ok ?: return null
        val key = runCatching { CommonSyncRules.backendKey(n.url, token) }.getOrNull() ?: return null
        val saved = try {
            runMutex.withLock {
                edit(strict = true) {
                    it.copy(
                        url = n.url, token = token, backendKey = key, authFailed = false, state = null, error = null,
                        backoffUntil = 0, rateLimitedUntil = 0, failCount = 0, lastOkAt = null, lastAttemptAt = null,
                        serverVersion = serverVersion?.take(40), clockSkewMs = null, peopleAccepted = false, peopleRefused = false,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        if (!saved) return null
        runCatching { settings.setRemindersOnThisDevice(ringHere) }
        val state = runOnce(SyncRunReason.USER)
        launchSafely { reminders()?.reconcile() }
        return state
    }

    override suspend fun syncNow(): SyncUiState = runOnce(SyncRunReason.USER)

    /**
     * v0.8 Show connect code: `dosis1:<url>#<token>` from the stored state; null when not connected, after
     * AUTH_FAILED, or on any error. Never logged, cached or put in an exception.
     */
    override suspend fun connectCode(): String? = try {
        val s = load()
        val url = s.url
        val token = s.token
        if (!s.configured || s.authFailed || url == null || token == null) null else ConnectQr.connectString(url, token)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    override suspend fun replaceToken(tokenInput: String): SyncUiState? {
        val s = runCatching { load() }.getOrNull() ?: return null
        val url = s.url ?: return null
        val here = runCatching { settings.current().remindersOnThisDevice }.getOrDefault(true)
        return connect(url, tokenInput, s.serverVersion, here)
    }

    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult {
        current?.cancel()
        val result = try {
            runMutex.withLock {
                val s = load()
                var deleted: Int? = null
                if (deleteServerData && s.url != null && s.token != null) {
                    val backend = backendFactory(s.url, s.token)
                    try {
                        deleted = withTimeout(timing.testTimeoutMs) { backend.deleteRemoteData().deleted }
                    } catch (e: TimeoutCancellationException) {
                        return@withLock SyncDisconnectResult.DeleteFailed(SyncUiState.OFFLINE, "timeout")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val f = CommonSyncRules.classify(e, backend.retryAfterMs)
                        return@withLock SyncDisconnectResult.DeleteFailed(f.state, f.code)
                    }
                }
                // Forget server, token, status and cursors; remember the backend key for the switch warning.
                edit { SyncSnapshot(previousKey = it.backendKey ?: it.previousKey, fingerprint = it.fingerprint) }
                unsentFlow.value = false
                // Not connected = this device always rings; keep the setting consistent for a later reconnect.
                runCatching { settings.setRemindersOnThisDevice(true) }
                SyncDisconnectResult.Done(deleted)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SyncDisconnectResult.DeleteFailed(SyncUiState.ERROR, "internal")
        }
        launchSafely { reminders()?.reconcile() }
        return result
    }

    /** Settings switch; the engine re-plans (and stops ringing when it no longer rings here, see [ringsOnThisDevice]). */
    override suspend fun setRemindersOnThisDevice(on: Boolean) {
        runCatching { settings.setRemindersOnThisDevice(on) }
        launchSafely { reminders()?.reconcile() }
    }

    // ---------------------------------------------------------------- v0.7 people (PeopleSync)

    override suspend fun fullPullV7Done(): Boolean = try {
        load().let { !it.configured || it.fullPullV7Done }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }

    override suspend fun checkPeopleSupport(): PeopleSupport = try {
        val s = load()
        val url = s.url
        val token = s.token
        if (!s.configured || url == null || token == null) {
            PeopleSupport.NO_SYNC
        } else if (s.peopleAccepted) {
            PeopleSupport.SUPPORTED
        } else {
            val fresh = try {
                if (SyncUrl.normalize(url, isDebug) !is SyncUrl.Result.Ok) null
                else withTimeout(timing.testTimeoutMs) { backendFactory(url, token).info() }
                    .takeIf { it.protocol == 1 }?.let { CommonSyncRules.sanitizeVersion(it.version) }
            } catch (e: TimeoutCancellationException) {
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (fresh != null) edit { it.copy(serverVersion = fresh.take(40)) }
            PeopleServerRules.decide(configured = true, personAccepted = false, freshVersion = fresh, storedVersion = s.serverVersion)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        PeopleSupport.UNREACHABLE
    }

    override suspend fun probeCollisions(url: String, token: String): Set<String>? {
        val t = CommonSyncRules.cleanToken(token) ?: return null
        val n = SyncUrl.normalize(url, isDebug) as? SyncUrl.Result.Ok ?: return null
        return try {
            withTimeout(timing.runTimeoutMs) { SyncEngine(repo(), backendFactory(n.url, t), engineState).probeCollisions() }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Desktop and web have no local-network permission. */
    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null

    override fun onLocalNetworkGranted() {
        launchSafely { runOnce(SyncRunReason.USER) }
    }

    private fun launchSafely(block: suspend () -> Unit) {
        try {
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // never into the caller (dose write path, alarm path); the status shows codes
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** Wraps the backend to read the server's clock from every exchange (skew = serverTime − midpoint of the call). */
    private class SkewProbe(private val inner: SyncBackend, private val now: () -> Long) : SyncBackend {
        var skewMs: Long? = null
            private set
        override val key: String get() = inner.key
        override suspend fun beginSession() = inner.beginSession()
        override suspend fun exchange(request: SyncRequest): SyncResponse {
            val t0 = now()
            val r = inner.exchange(request)
            val t1 = now()
            if (r.serverTime > 0) skewMs = r.serverTime - (t0 + t1) / 2
            return r
        }
    }

    companion object {
        /**
         * Decides this install's device id BEFORE the repository is built (desktop/web start-up), with the clone
         * guard: data copied from another machine gets a new id and forgets the sync state. [fingerprint] =
         * `DeviceIdentity.fingerprint(salt, machineId)` on desktop, a per-browser id or null on web.
         * Never throws: on errors the stored id is kept (or a fresh one when settings can't be read).
         */
        suspend fun resolveDeviceId(store: SyncStateStore, settings: SettingsStore, db: AppDatabase, fingerprint: String?): String {
            val stored = try {
                settings.deviceId()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return Uuid.random().toString()
            }
            val snapshot = try {
                SyncSnapshot.decode(store.read())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return stored
            }
            return DeviceIdentity.resolve(
                storedFingerprint = snapshot.fingerprint,
                currentFingerprint = fingerprint,
                syncStatePresent = snapshot.hasSyncState,
                storedDeviceId = stored,
                adoptAsNewDevice = { old ->
                    // As on Android: adopt v0.1 rows under the old id first, then a new id and no sync state.
                    runCatching { DosisRepository(db, old).adoptLegacyPlannedDoses() }
                    val id = settings.resetDeviceId()
                    // v0.7: a copy rings for everyone (the old machine's "don't ring for" choices aren't this one's).
                    runCatching { settings.clearRingMuted() }
                    store.write(SyncSnapshot(fingerprint = fingerprint).encode())
                    id
                },
                saveFingerprint = { fp ->
                    val cur = SyncSnapshot.decode(store.read())
                    if (cur.fingerprint != fp) store.write(cur.copy(fingerprint = fp).encode())
                },
            )
        }
    }
}
