package com.hazzatur.dosis.sync

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.BuildConfig
import com.hazzatur.dosis.reminders.AlarmService
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncEngine
import com.hazzatur.dosis.shared.sync.SyncUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns sync for the app (EXPERIMENTAL, off until the user connects a server in Settings → Data).
 *
 * Contract (called from the app shell and reminder paths):
 * - every public non-suspend method returns at once and NEVER throws; work runs in `graph.scope`;
 * - none of them is awaited while ReminderScheduler holds its mutex (a sync applies remote changes,
 *   which calls `scheduler.reconcile()`);
 * - nothing happens while no server is configured.
 *
 * Every run goes through ONE [mutex] around one `SyncEngine.syncOnce()`: the debounced local-change
 * run, WorkManager runs ("sync-soon" fallback, "sync-periodic"), app-open, the ringing pull, and
 * "Sync now". Two concurrent runs on one database would double-push and could store an older cursor.
 *
 * The constructor must not touch `graph.repo` (it is built after this object).
 */
class SyncController(private val app: Context, private val graph: AppGraph) {
    private val prefs = SyncPrefs.get(app)
    private val cipher = TokenCipher()
    private val mutex = Mutex()
    private val busy = MutableStateFlow(false)
    @Volatile private var current: Job? = null
    private val ringingActive = AtomicBoolean(false)
    private val fallbackLock = Mutex()
    private val coalescer = Coalescer(graph.scope, DEBOUNCE_MS) { runOnce(SyncReason.LOCAL) }

    /** Status for Settings and the Today banner (codes only, no payloads). */
    val status: StateFlow<SyncStatus> = combine(prefs.data, busy) { s, b -> SyncPolicy.statusOf(s, b) }
        .catch { emit(SyncStatus()) }
        .stateIn(graph.scope, SharingStarted.Eagerly, SyncStatus())

    /** v0.7: the last run had `person` records refused by the server (a v0.6 server, plan §4.6). */
    val oldServer: StateFlow<Boolean> = prefs.data.map { it.configured && it.peopleRefused }
        .catch { emit(false) }
        .stateIn(graph.scope, SharingStarted.Eagerly, false)

    // ---------------------------------------------------------------- hooks (never throw)

    /** A local user change happened: sync in ~3 s (changes in that window are coalesced). */
    fun requestSoon() = launchSafely {
        val s = prefs.snapshot()
        if (!s.configured || s.authFailed) return@launchSafely
        coalescer.trigger()
        enqueueFallback()
    }

    /** The app came to the foreground: sync if the last good sync is more than 5 minutes old. */
    fun onAppOpen() = launchSafely {
        val s = prefs.snapshot()
        if (!s.configured || s.authFailed) return@launchSafely
        enqueuePeriodic(ExistingPeriodicWorkPolicy.KEEP)
        val waitingForPermission = s.state == SyncState.NEEDS_LOCAL_NETWORK.name
        if (waitingForPermission || SyncPolicy.isAppOpenDue(System.currentTimeMillis(), s.lastOkAt)) runOnce(SyncReason.APP_OPEN)
    }

    /**
     * An alarm started ringing: pull now and every 30 s while it rings (at most 3 min), so a dose
     * logged on another phone silences this one (applyRemote → reconcile → AlarmService.silence).
     */
    fun onRinging() {
        try {
            if (!ringingActive.compareAndSet(false, true)) return
            graph.scope.launch {
                try {
                    val s = prefs.snapshot()
                    if (!s.configured || s.authFailed) return@launch
                    // AlarmService sets `ringing` in onStartCommand, which runs after startForegroundService()
                    // returned: wait for it, or this loop would see "not ringing" and never sync.
                    withTimeoutOrNull(RINGING_START_WAIT_MS) { AlarmService.ringing.first { it != null } } ?: return@launch
                    val end = System.currentTimeMillis() + RINGING_MAX_MS
                    while (AlarmService.ringing.value != null && System.currentTimeMillis() < end) {
                        runOnce(SyncReason.RINGING)
                        withTimeoutOrNull(RINGING_EVERY_MS) { AlarmService.ringing.first { it == null } }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "ringing pull stopped (${e::class.simpleName})")
                } finally {
                    ringingActive.set(false)
                }
            }
        } catch (e: Throwable) {
            ringingActive.set(false)
        }
    }

    /**
     * True when this phone may honour "Reminders on this device = off": a server is configured, the
     * token works and the last good sync is under 24 h old. Never throws; false on any error, so the
     * phone rings whenever in doubt.
     */
    suspend fun isConnected(): Boolean = try {
        withTimeoutOrNull(2_000) {
            val s = prefs.snapshot()
            SyncPolicy.connectedForReminders(s.configured, s.authFailed, s.lastOkAt, System.currentTimeMillis())
        } ?: false
    } catch (e: Throwable) {
        false
    }

    // ---------------------------------------------------------------- runs

    /** One serialized sync run. Never throws (except cancellation of the caller). @return resulting state */
    suspend fun runOnce(reason: SyncReason): SyncState = try {
        mutex.withLock { runLocked(reason) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "sync run failed (${e::class.simpleName})")
        SyncState.ERROR
    }

    /** From [SyncWorker]. A "sync-soon" fallback that finds nothing to do returns without network. */
    suspend fun runFromWorker(periodic: Boolean): SyncState {
        val s = prefs.snapshot()
        if (!s.configured) return SyncState.OFF
        if (s.authFailed) return SyncState.AUTH_FAILED
        if (!periodic) {
            val recent = s.lastOkAt != null && System.currentTimeMillis() - s.lastOkAt in 0 until FALLBACK_SKIP_MS
            val nothingDirty = runCatching { graph.repo.dirtyRecords(1).isEmpty() }.getOrDefault(false)
            if (recent && nothingDirty) return SyncState.OK
        }
        return runOnce(if (periodic) SyncReason.PERIODIC else SyncReason.WORKER)
    }

    private suspend fun runLocked(reason: SyncReason): SyncState {
        val s = prefs.snapshot()
        if (!s.configured || s.url == null) return SyncState.OFF
        if (s.authFailed) return SyncState.AUTH_FAILED
        val now = System.currentTimeMillis()
        if (!SyncPolicy.shouldAttempt(reason, now, s.backoffUntil, s.rateLimitedUntil)) {
            return s.state?.let { runCatching { SyncState.valueOf(it) }.getOrNull() } ?: SyncState.OFFLINE
        }
        val host = SyncUrl.hostOf(s.url)
        if (needsLocalNetwork(host)) {
            prefs.setState(SyncState.NEEDS_LOCAL_NETWORK, "local_network_permission")
            return SyncState.NEEDS_LOCAL_NETWORK
        }
        val token = withContext(Dispatchers.IO) { cipher.decrypt(s.tokenEnc) }
        if (token == null) {
            prefs.recordFailure(SyncState.AUTH_FAILED, "token_unreadable", 0, 0, s.failCount + 1)
            cancelWork()
            return SyncState.AUTH_FAILED
        }
        val backend = HttpSyncBackend.create(s.url, token, maxRateLimitRetries = 0)
        busy.value = true
        prefs.recordAttempt(now)
        val job = graph.scope.async(Dispatchers.IO) {
            try {
                withTimeout(RUN_TIMEOUT_MS) { SyncEngine(graph.repo, backend, prefs).syncOnce() }
            } catch (e: TimeoutCancellationException) {
                throw RunTimeoutException()
            }
        }
        current = job
        try {
            val result = job.await()
            prefs.recordSuccess(System.currentTimeMillis())
            runCatching {
                val (accepted, refused) = PeopleServerRules.afterRun(result.acceptedTables, result.rejectedTables, s.peopleAccepted, s.peopleRefused)
                if (accepted != s.peopleAccepted || refused != s.peopleRefused) prefs.recordPeopleTables(accepted, refused)
            }
            return SyncState.OK
        } catch (e: Throwable) {
            if (e is CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    job.cancel()
                    throw e
                }
                // The run itself was cancelled (disconnect): nothing to record.
                return SyncState.IDLE
            }
            var f = SyncPolicy.classify(e, backend.retryAfterMs)
            if (f.state == SyncState.OFFLINE && Build.VERSION.SDK_INT >= 37 && !localNetworkGranted() && resolvesToLocal(host)) {
                f = SyncPolicy.Failure(SyncState.NEEDS_LOCAL_NETWORK, "local_network_permission")
            }
            val fails = s.failCount + 1
            val t = System.currentTimeMillis()
            prefs.recordFailure(
                state = f.state,
                code = f.code,
                backoffUntil = t + SyncPolicy.backoffMs(fails),
                rateLimitedUntil = f.rateLimitedForMs?.let { t + it } ?: 0,
                failCount = fails,
            )
            if (f.state == SyncState.AUTH_FAILED) cancelWork()
            Log.i(TAG, "sync failed: ${f.code}")
            return f.state
        } finally {
            current = null
            busy.value = false
        }
    }

    // ---------------------------------------------------------------- connect / disconnect (Settings UI)

    sealed interface TestResult {
        data class Ok(val url: String, val host: String, val version: String, val clockSkewMs: Long) : TestResult
        data class BadUrl(val problem: SyncUrl.Problem) : TestResult
        data object BadToken : TestResult
        data object NeedsLocalNetwork : TestResult
        data class Failed(val state: SyncState, val code: String) : TestResult
    }

    /** Normalizes the URL and calls GET /api/v1/info with the token. Never throws. */
    suspend fun testConnection(urlInput: String, tokenInput: String): TestResult = try {
        when (val n = SyncUrl.normalize(urlInput, BuildConfig.DEBUG)) {
            is SyncUrl.Result.Invalid -> TestResult.BadUrl(n.problem)
            is SyncUrl.Result.Ok -> {
                val token = cleanToken(tokenInput)
                when {
                    token == null -> TestResult.BadToken
                    needsLocalNetwork(n.host) -> TestResult.NeedsLocalNetwork
                    else -> {
                        val backend = HttpSyncBackend.create(n.url, token, maxRateLimitRetries = 0)
                        try {
                            val info = withContext(Dispatchers.IO) { withTimeout(TEST_TIMEOUT_MS) { backend.info() } }
                            if (info.protocol != 1) TestResult.Failed(SyncState.ERROR, "unsupported_protocol")
                            else TestResult.Ok(n.url, n.host, SyncPolicy.sanitizeVersion(info.version), info.serverTime - System.currentTimeMillis())
                        } catch (e: CancellationException) {
                            if (e !is TimeoutCancellationException) throw e
                            TestResult.Failed(SyncState.OFFLINE, "timeout")
                        } catch (e: Exception) {
                            val f = SyncPolicy.classify(e, backend.retryAfterMs)
                            if (f.state == SyncState.OFFLINE && Build.VERSION.SDK_INT >= 37 && !localNetworkGranted() && resolvesToLocal(n.host)) {
                                TestResult.NeedsLocalNetwork
                            } else TestResult.Failed(f.state, f.code)
                        }
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        TestResult.Failed(SyncState.ERROR, "internal")
    }

    /** What the confirmation screen tells the user before the first merge. */
    data class Preflight(val medicines: Int, val loggedDoses: Int, val warning: SyncPolicy.SwitchWarning?)

    suspend fun preflight(url: String, token: String): Preflight = withContext(Dispatchers.IO) {
        val repo = graph.repo
        val meds = runCatching { repo.db.medications().all().size }.getOrDefault(0)
        val logged = runCatching { repo.db.doses().everything().count { !it.deleted && it.status != DoseStatus.PLANNED } }.getOrDefault(0)
        val exchanged = runCatching { repo.hasExchangedData() }.getOrDefault(true)
        val previous = runCatching { prefs.snapshot().previousKey }.getOrNull()
        Preflight(meds, logged, SyncPolicy.switchWarning(exchanged, previous, SyncPolicy.backendKey(url, cleanToken(token) ?: token)))
    }

    /**
     * Saves the server (token encrypted), sets "Reminders on this device", schedules the periodic
     * work and runs the first sync. The pre-sync safety copy is the caller's job (the user may have to
     * confirm continuing without one). @return state after the first run, or null if saving failed.
     */
    suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncState? {
        val token = cleanToken(tokenInput) ?: return null
        val enc = try {
            withContext(Dispatchers.IO) { cipher.encrypt(token) }
        } catch (e: Exception) {
            Log.w(TAG, "token encryption failed (${e::class.simpleName})")
            return null
        }
        mutex.withLock {
            prefs.saveConnection(url, enc, SyncPolicy.backendKey(url, token), serverVersion)
        }
        runCatching { graph.settings.setRemindersOnThisDevice(ringHere) }
        enqueuePeriodic(ExistingPeriodicWorkPolicy.UPDATE)
        val state = runOnce(SyncReason.USER)
        launchSafely { graph.scheduler.reconcile() }
        return state
    }

    // ---------------------------------------------------------------- v0.7 people (plan §4.4, §4.6, §4.7)

    /** See PeopleSync.fullPullV7Done: true when no server is configured. Never throws (false on errors: the prompt waits). */
    suspend fun fullPullV7Done(): Boolean = try {
        prefs.snapshot().let { !it.configured || it.fullPullV7Done }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    /** See PeopleSync.checkPeopleSupport: re-reads `/info` (plan §4.6, RT H7). Never throws. */
    suspend fun checkPeopleSupport(): PeopleSupport = try {
        val s = prefs.snapshot()
        if (!s.configured || s.url == null) {
            PeopleSupport.NO_SYNC
        } else if (s.peopleAccepted) {
            PeopleSupport.SUPPORTED
        } else {
            val fresh = readServerVersion(s.url, s.tokenEnc)
            if (fresh != null) prefs.setServerVersion(fresh)
            PeopleServerRules.decide(configured = true, personAccepted = false, freshVersion = fresh, storedVersion = s.serverVersion)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "people check failed (${e::class.simpleName})")
        PeopleSupport.UNREACHABLE
    }

    /** GET /api/v1/info with the saved token: the sanitized version, or null when it can't be read now. */
    private suspend fun readServerVersion(url: String, tokenEnc: String?): String? {
        if (needsLocalNetwork(SyncUrl.hostOf(url))) return null
        val token = withContext(Dispatchers.IO) { cipher.decrypt(tokenEnc) } ?: return null
        val backend = HttpSyncBackend.create(url, token, maxRateLimitRetries = 0)
        return try {
            val info = withContext(Dispatchers.IO) { withTimeout(TEST_TIMEOUT_MS) { backend.info() } }
            if (info.protocol == 1) SyncPolicy.sanitizeVersion(info.version) else null
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * See PeopleSync.probeCollisions (plan §4.7, lead Q2): called by the connect dialog before anything is saved or
     * uploaded. Pulls without pushing or applying. Null when the server couldn't be asked.
     */
    suspend fun probeCollisions(url: String, tokenInput: String): Set<String>? {
        val token = cleanToken(tokenInput) ?: return null
        return try {
            val backend = HttpSyncBackend.create(url, token, maxRateLimitRetries = 0)
            withContext(Dispatchers.IO) { withTimeout(RUN_TIMEOUT_MS) { SyncEngine(graph.repo, backend, prefs).probeCollisions() } }
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            null
        } catch (e: Throwable) {
            Log.w(TAG, "collision probe failed (${e::class.simpleName})")
            null
        }
    }

    /** "Sync now" (ignores back-off). */
    suspend fun syncNow(): SyncState = runOnce(SyncReason.USER)

    /**
     * v0.8 Settings → Show connect code: `dosis1:<url>#<token>` with the token decrypted by [TokenCipher]; null when not
     * connected, after AUTH_FAILED, or when the token can't be decrypted (the UI then says so). Never logged, cached or
     * put in an exception; the caller drops it when the code dialog closes.
     */
    suspend fun connectCode(): String? = try {
        val s = prefs.snapshot()
        val url = s.url
        if (!s.configured || s.authFailed || url == null) null
        else withContext(Dispatchers.IO) { cipher.decrypt(s.tokenEnc) }?.let { ConnectQr.connectString(url, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /** Replaces only the token (after AUTH_FAILED), keeping the server. */
    suspend fun replaceToken(tokenInput: String): SyncState? {
        val s = prefs.snapshot()
        val url = s.url ?: return null
        return connect(url, tokenInput, s.serverVersion, runCatching { graph.settings.current().remindersOnThisDevice }.getOrDefault(true))
    }

    sealed interface DisconnectResult {
        data class Done(val deletedOnServer: Int?) : DisconnectResult
        /** Deleting on the server failed; nothing was changed locally. */
        data class DeleteFailed(val state: SyncState, val code: String) : DisconnectResult
    }

    /**
     * Forget the server. Local data is kept. With [deleteServerData] the server copy is deleted first
     * (DELETE /api/v1/data); if that fails, nothing changes and the caller can retry or disconnect only.
     */
    suspend fun disconnect(deleteServerData: Boolean): DisconnectResult {
        current?.cancel()
        return mutex.withLock {
            val s = prefs.snapshot()
            var deleted: Int? = null
            if (deleteServerData && s.url != null) {
                val token = withContext(Dispatchers.IO) { cipher.decrypt(s.tokenEnc) }
                    ?: return@withLock DisconnectResult.DeleteFailed(SyncState.AUTH_FAILED, "token_unreadable")
                val backend = HttpSyncBackend.create(s.url, token, maxRateLimitRetries = 0)
                try {
                    deleted = withContext(Dispatchers.IO) { withTimeout(TEST_TIMEOUT_MS) { backend.deleteRemoteData().deleted } }
                } catch (e: CancellationException) {
                    if (e !is TimeoutCancellationException) throw e
                    return@withLock DisconnectResult.DeleteFailed(SyncState.OFFLINE, "timeout")
                } catch (e: Exception) {
                    val f = SyncPolicy.classify(e, backend.retryAfterMs)
                    return@withLock DisconnectResult.DeleteFailed(f.state, f.code)
                }
            }
            cancelWork(includingPeriodic = true)
            prefs.disconnect()
            cipher.deleteKey()
            // Not connected = this phone always rings; keep the setting consistent for a later reconnect.
            runCatching { graph.settings.setRemindersOnThisDevice(true) }
            DisconnectResult.Done(deleted)
        }.also { launchSafely { graph.scheduler.reconcile() } }
    }

    /** Settings switch. OFF also clears what is showing/ringing now; ON re-arms normally. */
    suspend fun setRemindersOnThisDevice(on: Boolean) {
        graph.settings.setRemindersOnThisDevice(on)
        if (!on && isConnected()) {
            runCatching { graph.notifications.visibleSlots().forEach { graph.notifications.cancelSlot(it) } }
            runCatching { AlarmService.silence(app) }
        }
        launchSafely { graph.scheduler.reconcile() }
    }

    /** Whether the connect flow must ask for ACCESS_LOCAL_NETWORK before talking to [host]. */
    fun needsLocalNetwork(host: String): Boolean =
        SyncPolicy.needsLocalNetworkPermission(Build.VERSION.SDK_INT, host, localNetworkGranted())

    /** Called after the user granted the local-network permission. */
    fun onLocalNetworkGranted() = launchSafely { runOnce(SyncReason.USER) }

    // ---------------------------------------------------------------- internals

    private fun localNetworkGranted(): Boolean =
        Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(app, PERMISSION_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** For hostnames (not literals): does it resolve to a LAN address? Only used after a failure. */
    private suspend fun resolvesToLocal(host: String): Boolean = withContext(Dispatchers.IO) {
        if (SyncUrl.isLocalNetworkHost(host)) return@withContext true
        runCatching {
            withTimeoutOrNull(3_000) {
                InetAddress.getAllByName(host.trim('[', ']')).any { it.isSiteLocalAddress || it.isLinkLocalAddress }
            } ?: false
        }.getOrDefault(false)
    }

    private fun cleanToken(input: String): String? = input.trim().takeIf { it.isNotEmpty() && it.length <= 512 && it.none(Char::isWhitespace) }

    private fun launchSafely(block: suspend () -> Unit) {
        try {
            graph.scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "sync hook failed (${e::class.simpleName})")
                }
            }
        } catch (e: Throwable) {
            // never into the caller (dose write path, alarm path)
        }
    }

    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** WorkManager fallback for [requestSoon] (process killed before the debounce ran). Bounded chain. */
    private suspend fun enqueueFallback() = fallbackLock.withLock {
        val wm = WorkManager.getInstance(app)
        val pending = runCatching { wm.getWorkInfosForUniqueWorkFlow(WORK_SOON).first() }.getOrDefault(emptyList())
        if (pending.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }) return@withLock
        wm.enqueueUniqueWork(
            WORK_SOON,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setInitialDelay(FALLBACK_DELAY_MS, TimeUnit.MILLISECONDS)
                .setConstraints(connected)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(SyncWorker.KEY_KIND to SyncWorker.KIND_SOON)) // never the URL or token
                .build(),
        )
    }

    private fun enqueuePeriodic(policy: ExistingPeriodicWorkPolicy) {
        runCatching {
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                WORK_PERIODIC,
                policy,
                PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                    .setConstraints(connected)
                    .setInputData(workDataOf(SyncWorker.KEY_KIND to SyncWorker.KIND_PERIODIC))
                    .build(),
            )
        }
    }

    private fun cancelWork(includingPeriodic: Boolean = true) {
        runCatching {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork(WORK_SOON)
            if (includingPeriodic) wm.cancelUniqueWork(WORK_PERIODIC)
        }
    }

    companion object {
        const val WORK_SOON = "sync-soon"
        const val WORK_PERIODIC = "sync-periodic"
        const val PERMISSION_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        private const val TAG = "DosisSync"
        private const val DEBOUNCE_MS = 3_000L
        private const val FALLBACK_DELAY_MS = 30_000L
        /** A fallback run finding nothing dirty and a good sync this recent skips the network. */
        private const val FALLBACK_SKIP_MS = 2 * 60_000L
        private const val RINGING_EVERY_MS = 30_000L
        private const val RINGING_MAX_MS = 3 * 60_000L
        private const val RINGING_START_WAIT_MS = 10_000L
        private const val RUN_TIMEOUT_MS = 5 * 60_000L
        private const val TEST_TIMEOUT_MS = 40_000L
    }
}
