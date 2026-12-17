package com.hazzatur.dosis.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.platform.SafetyCopies
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.platform.SafetyUndoTarget
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * In-memory [AppServices] for :ui jvm tests (screens rendered with runComposeUiTest, ViewModel logic).
 * Synthetic data only. Shared by every wave-1 package: add fields, don't fork it.
 */
class FakeServices(
    override val clock: Clock = FixedClock(Instant.parse("2026-12-14T15:00:00Z")),
    override val zone: TimeZone = TimeZone.of("America/Mexico_City"),
    override val sync: SyncUi? = null,
) : AppServices {
    override val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    override val repo: DosisRepository = DosisRepository(db, deviceId = "test-device", clock = clock)
    val preferences = MemoryPreferences()
    override val settings: SettingsStore = SettingsStore(preferences)
    override val reminders: FakeReminderHost = FakeReminderHost()
    override val safetyCopies: FakeSafetyCopies = FakeSafetyCopies()
    override val platform: Platform = Platform(name = Platform.DESKTOP, isDebug = true)
}

class FixedClock(var now: Instant) : Clock {
    override fun now(): Instant = now
}

/** A DataStore<Preferences> kept in memory (one per test; never on disk). */
class MemoryPreferences(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    private val mutex = Mutex()
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(state.value).also { state.value = it } }
}

class FakeReminderHost : ReminderHost {
    override val ringing = MutableStateFlow(false)
    var next: Long? = null
    var reconciles = 0
    var soundChanges = 0
    var tests = 0
    override fun nextAlarmAt(): Long? = next
    override suspend fun reconcile() { reconciles++ }
    override suspend fun soundChanged() { soundChanges++ }
    override suspend fun showTest() { tests++ }
    override val honestyText: StringResource? = null
}

class FakeSafetyCopies : SafetyCopies {
    val copies = mutableListOf<Pair<SafetyCopy, Backup?>>()
    var undo: SafetyUndoTarget? = null
    var failWrites = false
    override suspend fun write(reason: String): SafetyCopy? {
        if (failWrites) return null
        val c = SafetyCopy(id = "copy-${copies.size + 1}", at = 0L, reason = reason)
        copies.add(0, c to null)
        return c
    }
    override suspend fun list(): List<SafetyCopy> = copies.map { it.first }
    override suspend fun read(copy: SafetyCopy): Backup =
        copies.firstOrNull { it.first == copy }?.second ?: throw IllegalStateException("no content")
    override suspend fun markRestored(preRestore: SafetyCopy) { undo = SafetyUndoTarget(preRestore, 0L) }
    override suspend fun undoTarget(): SafetyUndoTarget? = undo
    override suspend fun clearUndo() { undo = null }
}

