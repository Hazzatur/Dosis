package com.hazzatur.dosis.sync

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncSwitchWarning
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.DeleteDataResult
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.MergeRules
import com.hazzatur.dosis.shared.sync.RejectedRecord
import com.hazzatur.dosis.shared.sync.ServerInfo
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncRecord
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import com.hazzatur.dosis.shared.sync.SyncUrl
import com.hazzatur.dosis.testing.MemoryPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.resources.StringResource
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val URL = "https://sync.example.test"
private const val TOKEN = "tok-good-1"

/** Wall clock + an offset the test moves ("time passes" without waiting). */
private class OffsetClock(var offsetMs: Long = 0) : Clock {
    override fun now(): Instant = Instant.fromEpochMilliseconds(System.currentTimeMillis() + offsetMs)
}

/** The server's semantics, enough for the controller: LWW per record, global seq cursor, epoch, bearer token. */
private class MockSyncServer {
    private val records = LinkedHashMap<String, Pair<Long, SyncRecord>>()
    private var seq = 0L
    var epoch = "e1"
    var validToken = TOKEN
    var forceStatus: Int? = null
    var retryAfter: String? = null
    var hangMs = 0L
    var protocol = 1
    var clockOffsetMs = 0L
    var throwOnSync: Throwable? = null
    /** v0.7: what /info reports, and tables refused as `unknown_table` (a v0.6 server refuses `person`). */
    var version = "9.9.9-test"
    var refuseTables: Set<String> = emptySet()
    /** Records received in pushes (a probe must never push). */
    val received = java.util.Collections.synchronizedList(ArrayList<SyncRecord>())
    val paths = java.util.Collections.synchronizedList(ArrayList<String>())
    val syncCalls get() = paths.count { it == "/api/v1/sync" }
    val size get() = synchronized(this) { records.size }

    val engine = MockEngine { req ->
        val path = req.url.encodedPath
        paths += path
        if (hangMs > 0) delay(hangMs)
        throwOnSync?.let { if (path == "/api/v1/sync") throw it }
        forceStatus?.let { st ->
            val h = retryAfter?.let { headersOf(HttpHeaders.RetryAfter, it) } ?: headersOf()
            return@MockEngine respond("""{"error":"forced"}""", HttpStatusCode.fromValue(st), h)
        }
        if (req.headers[HttpHeaders.Authorization] != "Bearer $validToken") {
            return@MockEngine respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized)
        }
        val json = HttpSyncBackend.json
        val now = System.currentTimeMillis() + clockOffsetMs
        val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
        when {
            path == "/api/v1/info" -> respond(json.encodeToString(ServerInfo.serializer(), ServerInfo(now, version, protocol)), HttpStatusCode.OK, jsonHeaders)
            path == "/api/v1/data" && req.method == HttpMethod.Delete -> {
                val n = synchronized(this) { records.size.also { records.clear(); epoch = epoch + "x" } }
                respond(json.encodeToString(DeleteDataResult.serializer(), DeleteDataResult(n, epoch)), HttpStatusCode.OK, jsonHeaders)
            }
            path == "/api/v1/sync" -> {
                val body = (req.body as TextContent).text
                val r = json.decodeFromString(SyncRequest.serializer(), body)
                val resp = synchronized(this) {
                    received += r.changes
                    val refused = r.changes.filter { it.table in refuseTables }
                    for (c in r.changes - refused.toSet()) {
                        val k = "${c.table}/${c.id}"
                        val old = records[k]?.second
                        if (old == null || MergeRules.newer(c.updatedAt, c.updatedBy, old.updatedAt, old.updatedBy)) {
                            records.remove(k)
                            records[k] = ++seq to c
                        }
                    }
                    val from = r.since?.toLongOrNull() ?: 0
                    val page = records.values.filter { it.first > from }.sortedBy { it.first }
                    SyncResponse(
                        cursor = seq.toString(), changes = page.map { it.second }, serverTime = now, epoch = epoch,
                        rejected = refused.map { RejectedRecord(it.table, it.id, "unknown_table") },
                    )
                }
                respond(json.encodeToString(SyncResponse.serializer(), resp), HttpStatusCode.OK, jsonHeaders)
            }
            else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound)
        }
    }

    fun backend(url: String, token: String) = HttpSyncBackend(url, token, HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
    }, maxRateLimitRetries = 0)
}

private class FakeHost : ReminderHost {
    override val ringing = MutableStateFlow(false)
    var reconciles = 0
    override fun nextAlarmAt(): Long? = null
    override suspend fun reconcile() { reconciles++ }
    override suspend fun soundChanged() {}
    override suspend fun showTest() {}
    override val honestyText: StringResource? = null
}

private val RX = """
{
  "prescription": { "title": "Synthetic" },
  "medications": [
    { "name": "Testamol", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 2 }, "zoneId": "America/Mexico_City" } }
  ]
}
""".trimIndent()

/** One desktop/web install: its own database, settings, store and controller. */
private class Install(
    val server: MockSyncServer,
    val clock: OffsetClock = OffsetClock(),
    val store: InMemorySyncStateStore = InMemorySyncStateStore(),
    isDebug: Boolean = false,
    pushImmediately: Boolean = false,
    timing: SyncTiming = FAST,
    name: String = "dev-a",
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    val settings = SettingsStore(MemoryPreferences())
    val host = FakeHost()
    lateinit var repo: DosisRepository
    val ctl = CommonSyncController(
        store, settings, repo = { repo }, reminders = { host }, scope = scope, isDebug = isDebug,
        pushImmediately = pushImmediately, clock = clock, backendFactory = server::backend, timing = timing,
    )

    init {
        repo = DosisRepository(db, name, clock, onLocalChange = { ctl.requestSoon() })
    }

    /**
     * Waits for the controller's coroutines before closing the database: closing it under a query that is still
     * running on another thread frees SQLite's memory under it (a JVM crash in sqlite3DbMallocRawNN, seen on CI).
     */
    fun close() = runBlocking {
        scope.coroutineContext[Job]!!.cancelAndJoin()
        db.close()
    }

    companion object {
        val FAST = SyncTiming(
            debounceMs = 150, periodicMs = 60 * 60_000L, tickMs = 60_000, ringingEveryMs = 100, ringingMaxMs = 700,
            resumeAfterMs = 5 * 60_000L, runTimeoutMs = 5_000, testTimeoutMs = 2_000,
        )
    }
}

private suspend fun waitUntil(ms: Long = 5_000, what: String = "condition", cond: suspend () -> Boolean) {
    try {
        withTimeout(ms) { while (!cond()) delay(10) }
    } catch (e: Exception) {
        throw AssertionError("timed out waiting for $what")
    }
}

class CommonSyncControllerTest {
    private val server = MockSyncServer()
    private val installs = ArrayList<Install>()
    private fun install(
        store: InMemorySyncStateStore = InMemorySyncStateStore(), isDebug: Boolean = false, pushImmediately: Boolean = false,
        timing: SyncTiming = Install.FAST, name: String = "dev-a",
    ) = Install(server, store = store, isDebug = isDebug, pushImmediately = pushImmediately, timing = timing, name = name).also { installs += it }

    @AfterTest fun close() = installs.forEach { it.close() }

    private suspend fun Install.connected(): Install {
        repo.importPrescription(PrescriptionFile.parse(RX))
        assertEquals(SyncUiState.OK, ctl.connect(URL, TOKEN, "9.9.9-test", ringHere = true))
        return this
    }

    @Test fun testConnectionCases() = runBlocking {
        val a = install()
        val ok = a.ctl.testConnection("sync.example.test/", " $TOKEN ")
        assertIs<SyncTestResult.Ok>(ok)
        assertEquals(URL, ok.url)
        assertEquals("9.9.9-test", ok.version)
        assertEquals(SyncTestResult.BadUrl(SyncUrl.Problem.CLEARTEXT_NOT_ALLOWED), a.ctl.testConnection("http://sync.example.test", TOKEN))
        assertEquals(SyncTestResult.BadUrl(SyncUrl.Problem.CLEARTEXT_NOT_ALLOWED), a.ctl.testConnection("http://localhost:18080", TOKEN), "release: https only")
        assertEquals(SyncTestResult.BadToken, a.ctl.testConnection(URL, "two words"))
        assertEquals(SyncTestResult.Failed(SyncUiState.AUTH_FAILED, "unauthorized"), a.ctl.testConnection(URL, "wrong"))
        server.protocol = 2
        assertEquals(SyncTestResult.Failed(SyncUiState.ERROR, "unsupported_protocol"), a.ctl.testConnection(URL, TOKEN))
        server.protocol = 1
        server.forceStatus = 302
        assertEquals(SyncTestResult.Failed(SyncUiState.ERROR, "redirect"), a.ctl.testConnection(URL, TOKEN))
        server.forceStatus = null
        server.hangMs = 3_000
        assertEquals(SyncTestResult.Failed(SyncUiState.OFFLINE, "timeout"), a.ctl.testConnection(URL, TOKEN))
        server.hangMs = 0
        // Debug builds may use a plain-http test server on localhost / 127.0.0.1 / 10.0.2.2 only.
        val d = install(isDebug = true)
        assertIs<SyncTestResult.Ok>(d.ctl.testConnection("http://localhost:18080", TOKEN))
        assertEquals(SyncTestResult.BadUrl(SyncUrl.Problem.CLEARTEXT_NOT_ALLOWED), d.ctl.testConnection("http://192.168.1.5:18080", TOKEN))
        assertNull(a.ctl.connect("http://localhost:18080", TOKEN, null, true), "connect re-checks https")
    }

    @Test fun connectSyncsAndPersistsAcrossRestarts() = runBlocking {
        val a = install().connected()
        assertTrue(server.size > 0, "local data was pushed")
        waitUntil(what = "status") { a.ctl.status.value.state == SyncUiState.OK }
        val st = a.ctl.status.value
        assertEquals("sync.example.test", st.serverHost)
        assertNotNull(st.lastSuccessAt)
        assertTrue(a.ctl.isConnected())
        assertTrue(a.host.reconciles >= 0)
        waitUntil(what = "reconcile after connect") { a.host.reconciles >= 1 }
        val snap = SyncSnapshot.decode(a.store.text)
        assertEquals(TOKEN, snap.token)
        assertTrue(snap.cursors.isNotEmpty() && snap.epochs.isNotEmpty())
        // A restart with the same store: configured, no re-push of everything (cursor kept).
        val b = Install(server, store = InMemorySyncStateStore(a.store.text)).also { installs += it }
        waitUntil(what = "status loaded") { b.ctl.status.value.state == SyncUiState.OK }
        assertTrue(b.ctl.isConnected())
    }

    @Test fun preflightWarnsOnlyWhenDataCouldMix() = runBlocking {
        val a = install()
        assertNull(a.ctl.preflight(URL, TOKEN).warning)
        a.connected()
        assertIs<SyncDisconnectResult.Done>(a.ctl.disconnect(deleteServerData = false))
        waitUntil(what = "status") { a.ctl.status.value.state == SyncUiState.OFF }
        val p = a.ctl.preflight(URL, TOKEN)
        assertEquals(1, p.medicines)
        assertEquals(SyncSwitchWarning.SAME_SERVER_AGAIN, p.warning)
        assertEquals(SyncSwitchWarning.OTHER_SOURCE, a.ctl.preflight("https://other.example.test", TOKEN).warning)
    }

    @Test fun backoffBlocksAutomaticRunsButNotTheUser() = runBlocking {
        val a = install().connected()
        server.forceStatus = 503
        assertEquals(SyncUiState.OFFLINE, a.ctl.syncNow())
        waitUntil(what = "status") { a.ctl.status.value.errorCode == "unavailable" }
        val snap = SyncSnapshot.decode(a.store.text)
        assertEquals(1, snap.failCount)
        assertTrue(snap.backoffUntil > System.currentTimeMillis() + 20_000, "30 s back-off")
        val calls = server.syncCalls
        a.repo.saveVital(a.repo.newVital()) // local change → debounced LOCAL run, blocked by the back-off
        delay(400)
        assertEquals(calls, server.syncCalls)
        a.ctl.onResume()
        delay(100)
        assertEquals(calls, server.syncCalls)
        server.forceStatus = null
        assertEquals(SyncUiState.OK, a.ctl.syncNow(), "Sync now ignores the back-off")
        assertEquals(0, SyncSnapshot.decode(a.store.text).failCount)
        assertEquals(30_000, CommonSyncRules.backoffMs(1))
        assertEquals(60_000, CommonSyncRules.backoffMs(2))
        assertEquals(30 * 60_000L, CommonSyncRules.backoffMs(20))
    }

    @Test fun rateLimitIsRespectedEvenWhileRinging() = runBlocking {
        val a = install().connected()
        server.forceStatus = 429
        server.retryAfter = "120"
        assertEquals(SyncUiState.OFFLINE, a.ctl.syncNow())
        waitUntil(what = "status") { a.ctl.status.value.errorCode == "rate_limited" }
        val calls = server.paths.size
        assertFalse(a.ctl.pullBeforeCatchUp(500))
        assertEquals(calls, server.paths.size, "no request inside Retry-After")
    }

    @Test fun authFailureStopsEverythingUntilANewToken() = runBlocking {
        val a = install().connected()
        a.settings.setRemindersOnThisDevice(false)
        assertFalse(a.ctl.ringsOnThisDevice(), "connected + off = silent here")
        server.validToken = "tok-new-2"
        assertEquals(SyncUiState.AUTH_FAILED, a.ctl.syncNow())
        waitUntil(what = "status") { a.ctl.status.value.errorCode == "unauthorized" }
        assertFalse(a.ctl.isConnected())
        assertTrue(a.ctl.ringsOnThisDevice(), "auth failed: rings again")
        val calls = server.paths.size
        a.repo.saveVital(a.repo.newVital())
        a.ctl.onResume()
        assertFalse(a.ctl.pullBeforeCatchUp(300))
        delay(400)
        assertEquals(calls, server.paths.size, "no automatic run after auth failed")
        assertEquals(SyncUiState.AUTH_FAILED, a.ctl.syncNow())
        assertEquals(SyncUiState.OK, a.ctl.replaceToken("tok-new-2"))
        waitUntil(what = "status") { a.ctl.status.value.state == SyncUiState.OK }
        assertFalse(a.settings.current().remindersOnThisDevice, "replaceToken keeps the setting")
    }

    /** v0.8 Show connect code: `dosis1:<url>#<token>` while connected with a working token, null otherwise. */
    @Test fun connectCodeOnlyWhileConnectedAndTheTokenWorks() = runBlocking {
        val a = install()
        assertNull(a.ctl.connectCode(), "not connected")
        a.connected()
        assertEquals("dosis1:$URL#$TOKEN", a.ctl.connectCode())
        assertEquals(SyncUrl.parseConnectString(a.ctl.connectCode()!!), URL to TOKEN)
        server.validToken = "tok-new-2"
        assertEquals(SyncUiState.AUTH_FAILED, a.ctl.syncNow())
        assertNull(a.ctl.connectCode(), "AUTH_FAILED: the old token is useless and not shown")
        assertEquals(SyncUiState.OK, a.ctl.replaceToken("tok-new-2"))
        assertEquals("dosis1:$URL#tok-new-2", a.ctl.connectCode())
        assertIs<SyncDisconnectResult.Done>(a.ctl.disconnect(deleteServerData = false))
        assertNull(a.ctl.connectCode(), "disconnected")
    }

    @Test fun ringingPullsEvery20sForAtMost3Min() = runBlocking {
        val a = install().connected()
        a.ctl.start()
        waitUntil(what = "start sync") { a.ctl.status.value.state == SyncUiState.OK && server.syncCalls >= 2 }
        delay(200)
        val before = server.syncCalls
        a.host.ringing.value = true
        waitUntil(what = "ringing pulls") { server.syncCalls >= before + 3 }
        a.host.ringing.value = false
        delay(250)
        val stopped = server.syncCalls
        delay(400)
        assertEquals(stopped, server.syncCalls, "no pulls once silenced")
        // Rings on and on: the loop gives up after ringingMaxMs.
        a.host.ringing.value = true
        delay(1_200)
        val capped = server.syncCalls
        delay(500)
        assertEquals(capped, server.syncCalls, "the loop stopped after its maximum")
        assertTrue(capped - stopped in 3..12, "pulled every ~100 ms for ~700 ms (${capped - stopped})")
    }

    @Test fun pullBeforeCatchUpSeesADoseTakenElsewhere() = runBlocking {
        val a = install().connected()
        val b = install(name = "dev-b")
        assertEquals(SyncUiState.OK, b.ctl.connect(URL, TOKEN, null, true))
        val dose = b.repo.db.doses().everything().first { it.status == DoseStatus.PLANNED }
        b.repo.take(dose.id)
        assertEquals(SyncUiState.OK, b.ctl.syncNow())
        assertEquals(DoseStatus.PLANNED, a.repo.db.doses().byIds(listOf(dose.id)).single().status)
        assertTrue(a.ctl.pullBeforeCatchUp())
        assertEquals(DoseStatus.TAKEN, a.repo.db.doses().byIds(listOf(dose.id)).single().status)
        // A hanging server: gives up after the timeout, never throws.
        server.hangMs = 3_000
        val t0 = System.currentTimeMillis()
        assertFalse(a.ctl.pullBeforeCatchUp(timeoutMs = 300))
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
        server.hangMs = 0
        // Not connected: returns at once.
        val c = install(name = "dev-c")
        assertFalse(c.ctl.pullBeforeCatchUp())
    }

    @Test fun clockSkewComesFromTheServerTime() = runBlocking {
        val a = install().connected()
        assertNull(CommonSyncRules.skewMinutes(a.ctl.clockSkewMs.value))
        server.clockOffsetMs = 10 * 60_000L
        assertEquals(SyncUiState.OK, a.ctl.syncNow())
        waitUntil(what = "skew") { a.ctl.clockSkewMs.value != null && a.ctl.clockSkewMs.value!! > 9 * 60_000L }
        assertEquals(10, CommonSyncRules.skewMinutes(a.ctl.clockSkewMs.value))
        assertEquals(10, CommonSyncRules.skewMinutes(-10 * 60_000L + 20_000))
        assertNull(CommonSyncRules.skewMinutes(5 * 60_000L))
        val t = a.ctl.testConnection(URL, TOKEN)
        assertIs<SyncTestResult.Ok>(t)
        assertTrue(t.clockSkewMs in 9 * 60_000L..11 * 60_000L)
        a.ctl.disconnect(false)
        waitUntil(what = "skew cleared") { a.ctl.clockSkewMs.value == null }
    }

    @Test fun disconnectWithServerDeleteFailureChangesNothing() = runBlocking {
        val a = install().connected()
        a.settings.setRemindersOnThisDevice(false)
        server.forceStatus = 503
        val r = a.ctl.disconnect(deleteServerData = true)
        assertEquals(SyncDisconnectResult.DeleteFailed(SyncUiState.OFFLINE, "unavailable"), r)
        assertTrue(a.ctl.status.value.configured)
        server.forceStatus = null
        val done = a.ctl.disconnect(deleteServerData = true)
        assertIs<SyncDisconnectResult.Done>(done)
        assertTrue((done.deletedOnServer ?: 0) > 0)
        assertEquals(0, server.size)
        waitUntil(what = "status") { a.ctl.status.value.state == SyncUiState.OFF }
        assertTrue(a.settings.current().remindersOnThisDevice, "not connected = rings here")
        val snap = SyncSnapshot.decode(a.store.text)
        assertNull(snap.token)
        assertNotNull(snap.previousKey)
        assertFalse(snap.token != null || snap.cursors.isNotEmpty())
    }

    @Test fun localChangesAreDebouncedIntoOneRun() = runBlocking {
        val a = install().connected()
        val calls = server.syncCalls
        repeat(3) { a.repo.saveVital(a.repo.newVital()) }
        waitUntil(what = "unsent") { a.ctl.unsent.value }
        delay(50)
        assertEquals(calls, server.syncCalls, "nothing before the debounce")
        waitUntil(what = "debounced run") { server.syncCalls > calls }
        delay(400)
        assertEquals(calls + 1, server.syncCalls, "three changes, one run")
        waitUntil(what = "sent") { !a.ctl.unsent.value }
        // Web: dose writes go out at once.
        val w = install(pushImmediately = true, timing = Install.FAST.copy(debounceMs = 5_000), name = "web")
        w.connected()
        val wc = server.syncCalls
        w.repo.saveVital(w.repo.newVital())
        waitUntil(ms = 1_500, what = "immediate push") { server.syncCalls > wc }
    }

    @Test fun periodicSyncUsesTheWallClock() = runBlocking {
        val a = install(timing = Install.FAST.copy(tickMs = 50, periodicMs = 15 * 60_000L)).connected()
        a.ctl.start()
        waitUntil(what = "start sync") { server.syncCalls >= 2 }
        delay(300)
        val calls = server.syncCalls
        assertEquals(calls, server.syncCalls)
        // "Suspend" for 16 minutes: the next tick sees an old sync and runs.
        a.clock.offsetMs += 16 * 60_000L
        waitUntil(what = "periodic run") { server.syncCalls > calls }
    }

    @Test fun remindersOnThisDeviceRule() = runBlocking {
        val a = install()
        a.settings.setRemindersOnThisDevice(false)
        assertTrue(a.ctl.ringsOnThisDevice(), "not connected: always rings")
        a.connected()
        a.settings.setRemindersOnThisDevice(false)
        assertFalse(a.ctl.ringsOnThisDevice())
        a.ctl.setRemindersOnThisDevice(true)
        assertTrue(a.ctl.ringsOnThisDevice())
        // Stale (> 24 h without a good sync): rings again.
        a.settings.setRemindersOnThisDevice(false)
        a.clock.offsetMs += 25 * 3_600_000L
        assertTrue(a.ctl.ringsOnThisDevice())
    }

    @Test fun cloneGuardGivesACopiedInstallANewIdAndNoSyncState() = runBlocking {
        // Start-up order on desktop/web: resolveDeviceId BEFORE the controller and the repository are built.
        val store = InMemorySyncStateStore()
        val settings = SettingsStore(MemoryPreferences())
        val idDb = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        try {
            val fpA = com.hazzatur.dosis.shared.sync.DeviceIdentity.fingerprint("salt", "machine-a")
            val first = CommonSyncController.resolveDeviceId(store, settings, idDb, fpA)
            install(store = store).connected()
            assertEquals(fpA, SyncSnapshot.decode(store.text).fingerprint, "the controller keeps the fingerprint")
            assertEquals(first, CommonSyncController.resolveDeviceId(store, settings, idDb, fpA), "same machine: same id")
            assertTrue(SyncSnapshot.decode(store.text).configured)
            // The same files on another machine.
            val copy = InMemorySyncStateStore(store.text)
            val fpB = com.hazzatur.dosis.shared.sync.DeviceIdentity.fingerprint("salt", "machine-b")
            val second = CommonSyncController.resolveDeviceId(copy, settings, idDb, fpB)
            assertNotEquals(first, second)
            val wiped = SyncSnapshot.decode(copy.text)
            assertFalse(wiped.configured)
            assertNull(wiped.previousKey)
            assertEquals(fpB, wiped.fingerprint)
            // Sync state from elsewhere without any fingerprint: also a copy.
            val foreign = InMemorySyncStateStore(SyncSnapshot(url = URL, token = TOKEN).encode())
            assertNotEquals(second, CommonSyncController.resolveDeviceId(foreign, settings, idDb, fpB))
        } finally {
            idDb.close()
        }
    }

    @Test fun errorCodes() {
        assertEquals("tls", CommonSyncRules.classify(SyncUnavailableException("x", RuntimeException(SSLHandshakeException("h"))), null).code)
        assertEquals("tls", classifyError(SyncUnavailableException("x", CertPathValidatorException("c"))))
        assertEquals("cleartext", classifyError(java.net.UnknownServiceException("CLEARTEXT communication not permitted")))
        assertEquals("unavailable", classifyError(java.net.ConnectException("refused")))
        assertEquals(CommonSyncRules.Failure(SyncUiState.AUTH_FAILED, "unauthorized"), CommonSyncRules.classify(SyncAuthException("u"), null))
        assertEquals(CommonSyncRules.Failure(SyncUiState.OFFLINE, "rate_limited", 5_000), CommonSyncRules.classify(SyncUnavailableException("r"), 5_000))
        assertEquals("badcode_", CommonSyncRules.classify(SyncRequestException("Bad Code!_", "m"), null).code)
        assertEquals(CommonSyncRules.Failure(SyncUiState.OFFLINE, "timeout"), CommonSyncRules.classify(SyncRunTimeoutException(), null))
        assertEquals(CommonSyncRules.Failure(SyncUiState.ERROR, "internal"), CommonSyncRules.classify(IllegalStateException("Testamol"), null))
    }

    @Test fun storeSurvivesGarbageAndWriteFailures() = runBlocking {
        assertEquals(SyncSnapshot(), SyncSnapshot.decode("{not json"))
        val s = SyncSnapshot(url = URL, token = TOKEN, cursors = mapOf("k" to "1"), clockSkewMs = -5, fingerprint = "f")
        assertEquals(s, SyncSnapshot.decode(s.encode()))
        val failing = object : SyncStateStore {
            override suspend fun read(): String? = throw java.io.IOException("disk")
            override suspend fun write(text: String?) = throw java.io.IOException("disk")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        try {
            val repo = DosisRepository(db, "x")
            val ctl = CommonSyncController(failing, SettingsStore(MemoryPreferences()), { repo }, { null }, scope, isDebug = false, backendFactory = server::backend)
            assertEquals(SyncUiState.OFF, ctl.syncNow())
            assertNull(ctl.connect(URL, TOKEN, null, true), "a token that can't be saved is not used")
            assertTrue(ctl.ringsOnThisDevice())
        } finally {
            // The coroutines first, then the database (see Install.close).
            scope.coroutineContext[Job]!!.cancelAndJoin()
            db.close()
        }
    }

    // ---------------------------------------------------------------- v0.7 people (package Y)

    private val rx2 = RX.replace("Synthetic", "Synthetic two").replace("Testamol", "Placebina")

    @Test fun fullPullV7DoneIsPersistedAndStartsFalse() = runBlocking {
        val a = install()
        assertTrue(a.ctl.fullPullV7Done(), "nothing configured: nothing to wait for")
        assertFalse(SyncSnapshot.decode(a.store.text).fullPullV7Done)
        a.connected()
        assertTrue(SyncSnapshot.decode(a.store.text).fullPullV7Done, "set after the first good run")
        assertTrue(a.ctl.fullPullV7Done())
        // A restart keeps it; an old (v0.6) state text without the key reads as false.
        val b = Install(server, store = InMemorySyncStateStore(a.store.text)).also { installs += it }
        assertTrue(b.ctl.fullPullV7Done())
        val v06 = SyncSnapshot.decode(a.store.text).copy(fullPullV7Done = false).encode().replace(",\"fullPullV7Done\":false", "")
        assertFalse(SyncSnapshot.decode(v06).fullPullV7Done)
        val c = Install(server, store = InMemorySyncStateStore(v06)).also { installs += it }
        assertFalse(c.ctl.fullPullV7Done(), "configured, re-pull still pending")
        assertEquals(SyncUiState.OK, c.ctl.syncNow())
        assertTrue(c.ctl.fullPullV7Done())
        // Disconnect forgets it with the rest (a reconnect pulls everything again anyway).
        a.ctl.disconnect(deleteServerData = false)
        assertFalse(SyncSnapshot.decode(a.store.text).fullPullV7Done)
    }

    @Test fun oldServerRefusesAddPersonAndNewServerAllowsIt() = runBlocking {
        val a = install().connected()
        assertEquals(PeopleSupport.SUPPORTED, a.ctl.checkPeopleSupport(), "9.9.9 >= 0.7.0")
        server.version = "0.6.0"
        assertEquals(PeopleSupport.OLD_SERVER, a.ctl.checkPeopleSupport(), "/info is re-read every time")
        // A person record refused as unknown_table: the status note, and still refused.
        server.refuseTables = setOf("person")
        a.repo.addPerson("Persona Dos", "Dos")
        assertEquals(SyncUiState.OK, a.ctl.syncNow())
        assertTrue(a.ctl.oldServer.value)
        assertEquals(PeopleSupport.OLD_SERVER, a.ctl.checkPeopleSupport())
        // The server is updated: the person is accepted on the next run, and adding is allowed without asking /info.
        server.refuseTables = emptySet()
        assertEquals(SyncUiState.OK, a.ctl.syncNow())
        waitUntil(what = "note cleared") { !a.ctl.oldServer.value }
        server.hangMs = 3_000
        assertEquals(PeopleSupport.SUPPORTED, a.ctl.checkPeopleSupport(), "an accepted person record proves it")
        server.hangMs = 0
        // Offline and never proven: refused as unreachable (never guessed as supported).
        val b = install(name = "dev-b")
        server.version = "0.6.0"
        assertEquals(SyncUiState.OK, b.ctl.connect(URL, TOKEN, "0.6.0", ringHere = true))
        server.forceStatus = 503
        assertEquals(PeopleSupport.UNREACHABLE, b.ctl.checkPeopleSupport())
        server.forceStatus = null
        assertEquals(PeopleSupport.NO_SYNC, install(name = "dev-c").ctl.checkPeopleSupport())
    }

    @Test fun collisionProbeRefusesBeforeAnyUpload() = runBlocking {
        val a = install().connected()
        val serverBefore = server.size
        // B imported the SAME prescription file on its own: same content ids as A's on the server.
        val b = install(name = "dev-b")
        b.repo.importPrescription(PrescriptionFile.parse(RX))
        val flow = ConnectPeople(b.repo)
        val plan = flow.plan()
        assertTrue(plan.probe && plan.rekey)
        val receivedBefore = server.received.size
        val out = flow.prepare(plan, "Persona Dos") { b.ctl.probeCollisions(URL, TOKEN) }
        assertIs<ConnectPeople.Outcome.Collision>(out)
        assertEquals(receivedBefore, server.received.size, "the probe pushed nothing")
        assertEquals(serverBefore, server.size)
        assertTrue(b.repo.db.medications().all().all { it.personId == com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID }, "nothing re-keyed")
        assertFalse(b.ctl.status.value.configured, "nothing saved")
        // Unreachable server: refused too (nothing was checked).
        server.forceStatus = 503
        assertEquals(ConnectPeople.Outcome.ProbeFailed, flow.prepare(plan, "Persona Dos") { b.ctl.probeCollisions(URL, TOKEN) })
        server.forceStatus = null
        assertTrue(a.ctl.isConnected())
    }

    @Test fun firstConnectReKeysTheLocalDefaultPerson() = runBlocking {
        val a = install().connected()
        // C has its own (different) prescription and never synced: its medicines become "Persona Dos" before the upload.
        val c = install(name = "dev-c")
        c.repo.importPrescription(PrescriptionFile.parse(rx2))
        val flow = ConnectPeople(c.repo)
        val plan = flow.plan()
        assertTrue(plan.probe && plan.rekey)
        assertEquals(ConnectPeople.Outcome.NameRequired, flow.prepare(plan, "  ") { c.ctl.probeCollisions(URL, TOKEN) })
        val ready = flow.prepare(plan, "Persona Dos") { c.ctl.probeCollisions(URL, TOKEN) }
        assertIs<ConnectPeople.Outcome.Ready>(ready)
        val id = assertNotNull(ready.personId)
        assertTrue(id.startsWith("person-") && id != com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID)
        assertEquals(SyncUiState.OK, c.ctl.connect(URL, TOKEN, "9.9.9-test", ringHere = true))
        assertTrue(server.received.any { it.table == "person" && it.id == id }, "the new person was uploaded")
        // A (the household) keeps its own default person's medicine; C's medicine arrives under C's person.
        assertEquals(SyncUiState.OK, a.ctl.syncNow())
        val meds = a.repo.db.medications().all()
        assertEquals(com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID, meds.single { it.name == "Testamol" }.personId)
        assertEquals(id, meds.single { it.name == "Placebina" }.personId)
        assertEquals("Persona Dos", a.repo.person(id)?.name)
        assertEquals("Persona", a.repo.person(id)?.label, "label = the name's first word (RT L2)")
        // A database that exchanged data before needs neither step.
        assertEquals(ConnectPeople.Plan.NONE, ConnectPeople(a.repo).plan())
    }

    @Test fun peopleFlowsWriteNoNamesOrTokensToStdoutOrStderr() = runBlocking {
        val out = java.io.ByteArrayOutputStream()
        val (o, e) = System.out to System.err
        val sink = java.io.PrintStream(out, true)
        System.setOut(sink)
        System.setErr(sink)
        try {
            install().connected()
            val c = install(name = "dev-c")
            c.repo.importPrescription(PrescriptionFile.parse(rx2))
            val flow = ConnectPeople(c.repo)
            flow.prepare(flow.plan(), "Persona Dos") { c.ctl.probeCollisions(URL, TOKEN) }
            c.ctl.connect(URL, TOKEN, "0.6.0", ringHere = true)
            server.version = "0.6.0"
            c.ctl.checkPeopleSupport()
            server.forceStatus = 401
            c.ctl.checkPeopleSupport()
            c.ctl.probeCollisions(URL, TOKEN)
            server.forceStatus = null
        } finally {
            System.setOut(o)
            System.setErr(e)
        }
        val text = out.toString()
        for (secret in listOf("Persona", "Placebina", "Testamol", TOKEN)) assertFalse(secret in text, "printed: $secret")
    }
}
