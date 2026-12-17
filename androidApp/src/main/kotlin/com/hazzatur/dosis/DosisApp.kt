package com.hazzatur.dosis

import android.app.Application
import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.data.AutoBackup
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.data.settingsDataStore
import com.hazzatur.dosis.reminders.Notifications
import com.hazzatur.dosis.reminders.ReminderScheduler
import com.hazzatur.dosis.reminders.WatchdogWorker
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.sync.CloneGuard
import com.hazzatur.dosis.sync.SyncController
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Hand-wired dependency graph. */
class AppGraph(context: Context) {
    val app: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app.settingsDataStore)

    val db: AppDatabase = Room.databaseBuilder<AppDatabase>(app, app.getDatabasePath(AppDatabase.FILE_NAME).absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(*AppDatabase.MIGRATIONS)
        .build()

    val notifications = Notifications(app, settings)
    val scheduler = ReminderScheduler(app, this)
    // Declared before repo: repo's onLocalChange lambda calls it.
    val sync = SyncController(app, this)
    val autoBackup = AutoBackup(app, db)
    val widgets = com.hazzatur.dosis.widget.WidgetUpdater(app)

    val repo: DosisRepository = DosisRepository(
        db = db,
        // Device id is tiny and read once; blocking here keeps the graph simple.
        deviceId = runBlocking { CloneGuard.resolveDeviceId(app, settings, db) },
        onRemindersChanged = { scheduler.reconcile() },
        // Only queues work; must never throw into the write path.
        onLocalChange = { runCatching { sync.requestSoon() } },
    ).also { r ->
        // v0.7: which people ring on THIS phone. The repo fails open (RingScope.ALL) if this throws.
        r.ringScope = {
            val s = settings.current()
            com.hazzatur.dosis.shared.reminders.RingScope(
                connectedFresh = sync.isConnected(),
                master = s.remindersOnThisDevice,
                muted = s.ringMutedPeople,
                livePeople = r.livePersonIds(),
            )
        }
    }

    /** What the shared UI (:ui) sees. Lazy: alarm and boot cold starts never build it. */
    val services: com.hazzatur.dosis.platform.AppServices by lazy { com.hazzatur.dosis.platform.AndroidServices(this) }
}

class DosisApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.scope.launch {
            // Shared doctor reports are temporary: never keep health data in the cache between app runs.
            runCatching { java.io.File(cacheDir, "reports").deleteRecursively() }
            graph.notifications.ensureChannels()
            graph.repo.extendHorizons()
            graph.scheduler.reconcile()
            // Keep the optional daily folder backup scheduled (KEEP policy: no-op when already enqueued).
            if (graph.settings.current().autoBackupFolder != null) {
                runCatching { com.hazzatur.dosis.backup.AutoBackupWorker.schedule(this@DosisApp) }
            }
        }
        WatchdogWorker.enqueue(this)
    }
}

val Context.graph: AppGraph get() = (applicationContext as DosisApp).graph
