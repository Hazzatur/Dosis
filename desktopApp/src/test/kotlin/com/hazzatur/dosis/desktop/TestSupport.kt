package com.hazzatur.dosis.desktop

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.desktop.engine.DesktopReminderEngine
import com.hazzatur.dosis.desktop.engine.DesktopRingScope
import com.hazzatur.dosis.desktop.engine.ReminderTexts
import com.hazzatur.dosis.desktop.engine.WindowControl
import com.hazzatur.dosis.desktop.engine.ZoneWatcher
import com.hazzatur.dosis.desktop.notify.DesktopNotice
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.desktop.notify.NotifierCaps
import com.hazzatur.dosis.desktop.notify.NotifierListener
import com.hazzatur.dosis.desktop.sound.AlarmSound
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlin.time.Instant

val MX: TimeZone = TimeZone.of("America/Mexico_City")

/** Local time in Mexico City, 14 December 2026 (+[day] days). */
fun mx(h: Int, m: Int = 0, day: Int = 0): Long = LocalDateTime(2026, 12, 14 + day, h, m).toInstant(MX).toEpochMilliseconds()

class FakeClock(var ms: Long) : Clock {
    override fun now(): Instant = Instant.fromEpochMilliseconds(ms)
    fun set(h: Int, m: Int = 0, day: Int = 0) { ms = mx(h, m, day) }
}

class MemoryPreferences(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    private val mutex = Mutex()
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}

class FakeNotifier(var caps: NotifierCaps = NotifierCaps(daemon = true, actions = true, inhibited = false)) : Notifier {
    data class Shown(val id: Int, val notice: DesktopNotice, val replaces: Int)

    val shown = CopyOnWriteArrayList<Shown>()
    val closed = CopyOnWriteArrayList<Int>()
    var lis: NotifierListener? = null
    private var nextId = 100
    var failShow = false

    override suspend fun caps(): NotifierCaps = caps
    override suspend fun show(notice: DesktopNotice, replacesId: Int): Int? {
        if (failShow) return null
        val id = if (replacesId > 0) replacesId else ++nextId
        shown += Shown(id, notice, replacesId)
        return id
    }
    override suspend fun close(id: Int) { closed += id }
    override fun setListener(listener: NotifierListener) { lis = listener }
    override fun shutdown() {}
}

class FakeSound : AlarmSound {
    var starts = 0
    var stops = 0
    var lastLoop: Boolean? = null
    var lastMaxMs = 0L
    override var playing = false
    override fun start(maxMs: Long, loop: Boolean): Boolean { starts++; lastLoop = loop; lastMaxMs = maxMs; playing = true; return true }
    override fun stop() { stops++; playing = false }
}

/** Plain English, no resources: tests check what goes where, not the translations. */
class FakeTexts : ReminderTexts {
    override suspend fun slotTitle(count: Int, time: String) = "$time · $count due"
    override suspend fun personTitle(label: String, count: Int, time: String) = "$label · $time · $count due"
    override suspend fun takeAllPerson(label: String) = "Take all · $label"
    override suspend fun takeRefused() = "NOT LOGGED"
    override suspend fun numbered(n: Int) = "Person $n"
    override suspend fun catchUp(time: String) = "CATCH-UP $time"
    override suspend fun openToSee() = "Open Dosis"
    override suspend fun again() = "Again"
    override suspend fun takeAll() = "Take all"
    override suspend fun snooze(minutes: Int) = "Snooze $minutes"
    override suspend fun open() = "Open"
    override suspend fun testTitle() = "Test"
    override suspend fun testBody() = "Test body"
    override fun time(epochMs: Long): String = java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.of(MX.id)).toLocalTime().toString()
    override fun medLine(med: MedicationEntity) = med.name
}

class FakeSync(var connected: Boolean = true, val onSync: suspend () -> Unit = {}) : SyncUi {
    var syncs = 0
    override val status: StateFlow<SyncUiStatus> = MutableStateFlow(SyncUiStatus(SyncUiState.OK))
    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult = SyncTestResult.BadToken
    override suspend fun preflight(url: String, token: String) = SyncPreflight(0, 0, null)
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? = null
    override suspend fun syncNow(): SyncUiState { syncs++; onSync(); return SyncUiState.OK }
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = null
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = SyncDisconnectResult.Done(null)
    override suspend fun setRemindersOnThisDevice(on: Boolean) {}
    override suspend fun isConnected(): Boolean = connected
    @androidx.compose.runtime.Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}
}

/** Everything the engine needs, in memory, on a fake clock in Mexico City. */
class Harness(
    startMs: Long,
    val notifier: Notifier = FakeNotifier(),
    var sync: SyncUi? = null,
    zones: ZoneWatcher? = null,
) {
    val clock = FakeClock(startMs)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    val prefsStore = MemoryPreferences()
    val settings = SettingsStore(prefsStore)
    val prefs = DesktopPrefs(prefsStore)
    val sound = FakeSound()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var raises = 0
    lateinit var engine: DesktopReminderEngine
    val repo = DosisRepository(db, deviceId = "desktop-test", clock = clock, onRemindersChanged = { engine.wakeUp() })

    init {
        // The same wiring as DesktopServices, on the harness's (swappable) sync.
        DesktopRingScope.wire(repo, settings) { sync?.isConnected() ?: false }
        engine = DesktopReminderEngine(
            repo = repo, db = db, settings = settings, prefs = prefs, clock = clock, notifier = notifier, sound = sound,
            texts = FakeTexts(), scope = scope, window = WindowControl { raises++ }, sync = { sync }, zones = zones,
            zone = { MX }, testDelayMs = 0,
        )
    }

    val fake: FakeNotifier get() = notifier as FakeNotifier

    suspend fun import(json: String) {
        repo.importPrescription(PrescriptionFile.parse(json))
    }

    suspend fun at(h: Int, m: Int = 0, day: Int = 0) {
        clock.set(h, m, day)
        engine.tick()
    }

    /** The scope's coroutines first, then the database: closing it under a running query can crash the JVM. */
    fun close() = runBlocking {
        scope.coroutineContext[Job]!!.cancelAndJoin()
        db.close()
    }
}

/** Synthetic: one medicine at 08:00 and 20:00 every day from 14 Dec 2026. */
val TWICE_DAILY = """
{
  "prescription": { "title": "Synthetic" },
  "medications": [
    { "name": "Testamol", "strength": "500 mg", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14", "times": ["08:00", "20:00"] }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } }
  ]
}
""".trimIndent()

/** Synthetic: one medicine every 4 h from 08:00 on 14 Dec 2026. */
val EVERY_4H = """
{
  "prescription": { "title": "Synthetic" },
  "medications": [
    { "name": "Placebina", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-14T14:00:00Z", "everyMinutes": 240 }, "end": { "type": "days", "days": 3 }, "zoneId": "America/Mexico_City" } }
  ]
}
""".trimIndent()
