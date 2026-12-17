package com.hazzatur.dosis.desktop

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.desktop.engine.DesktopReminderEngine
import com.hazzatur.dosis.desktop.engine.DesktopRingScope
import com.hazzatur.dosis.desktop.engine.ResourceTexts
import com.hazzatur.dosis.desktop.engine.ReminderTexts
import com.hazzatur.dosis.desktop.engine.WindowControl
import com.hazzatur.dosis.desktop.engine.ZoneWatcher
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.desktop.sound.AlarmSound
import com.hazzatur.dosis.desktop.sync.DesktopSync
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.platform.SafetyCopies
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.sync.CommonSyncController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * The desktop's [AppServices]: Room on `$data/dosis.db` (bundled SQLite, the same migrations as Android, never
 * destructive), the one settings DataStore, safety copies in `$data/safety/`, and [DesktopReminderEngine] as the
 * ReminderHost. Build it only after [SingleInstance.tryAcquire] succeeded.
 */
class DesktopServices(
    val paths: DesktopPaths,
    notifier: Notifier,
    sound: AlarmSound,
    override val clock: Clock = Clock.System,
    texts: ReminderTexts = ResourceTexts(),
    window: WindowControl = WindowControl {},
    zones: ZoneWatcher? = ZoneWatcher(),
    val autostart: Autostart = Autostart(paths.autostartFile, Autostart.currentCommand()),
    /** False when the desktop has no system tray (set by the window host). */
    var hasTray: Boolean = true,
) : AppServices {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val dataStore = run {
        paths.createDirs()
        openSettingsDataStore(paths.settingsFile)
    }
    override val settings: SettingsStore = SettingsStore(dataStore)
    val prefs: DesktopPrefs = DesktopPrefs(dataStore)

    override val db: AppDatabase = run {
        // Private from the start: SQLite gives its journal files the database file's mode.
        PrivateFiles.file(paths.database)
        Room.databaseBuilder<AppDatabase>(name = paths.database.toAbsolutePath().toString())
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
    }

    override val platform: Platform = Platform(
        name = Platform.DESKTOP,
        isDebug = System.getenv("DOSIS_DEBUG") == "1",
        // Set by the jpackage launcher in the AppImage; blank when run from Gradle.
        version = System.getProperty("jpackage.app-version").orEmpty(),
    )

    private val syncStore = DesktopSync.store(paths)
    private lateinit var engineRef: DesktopReminderEngine
    private lateinit var repoRef: DosisRepository

    /** Sync with the user's server (Y). Built before the repository: its device id comes from the clone guard. */
    val syncController: CommonSyncController = DesktopSync.controller(
        store = syncStore, settings = settings, repo = { repoRef }, reminders = { if (::engineRef.isInitialized) engineRef else null },
        scope = scope, isDebug = platform.isDebug, clock = clock,
    )
    override val sync: SyncUi get() = syncController

    override val repo: DosisRepository = DosisRepository(
        db = db,
        // Clone guard first (Y): tiny and read once; blocking keeps the graph simple (as on Android).
        deviceId = runBlocking { DesktopSync.deviceId(syncStore, settings, db) },
        clock = clock,
        onRemindersChanged = { if (::engineRef.isInitialized) engineRef.wakeUp() },
        // Only queues work; must never throw into the write path.
        onLocalChange = { runCatching { syncController.requestSoon() } },
    ).also {
        repoRef = it
        // v0.7: which people ring on THIS computer (plan §5.1; fails open to everyone).
        DesktopRingScope.wire(it, settings) { syncController.isConnected() }
    }

    val engine: DesktopReminderEngine = DesktopReminderEngine(
        repo = repo, db = db, settings = settings, prefs = prefs, clock = clock, notifier = notifier, sound = sound,
        texts = texts, scope = scope, window = window, sync = { syncController }, zones = zones,
    ).also { engineRef = it }

    override val zone: TimeZone get() = TimeZone.currentSystemDefault()
    override val reminders get() = engine

    override val safetyCopies: SafetyCopies = DesktopSafetyCopies(
        dir = paths.safetyDir,
        snapshot = { now -> Backup.encode(Backup.from(db, now)) },
        clock = { clock.now().toEpochMilliseconds() },
    )

    /** Files that libraries created with the umask's mode (DataStore, SQLite's WAL) go back to 0600. */
    fun tightenFiles() = PrivateFiles.tighten(paths.data)

    /**
     * Stops the background work first, then closes the database: a write still running when the database closes can
     * crash in SQLite's native code. The wait is bounded so a stuck job can't keep the app from quitting.
     */
    fun close() {
        runCatching { runBlocking { withTimeoutOrNull(2_000) { scope.coroutineContext[Job]?.cancelAndJoin() } } }
        runCatching { db.close() }
    }
}
