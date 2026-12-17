package com.hazzatur.dosis.desktop.sync

import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.desktop.DesktopPaths
import com.hazzatur.dosis.desktop.Log
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.DeviceIdentity
import com.hazzatur.dosis.sync.CommonSyncController
import com.hazzatur.dosis.sync.SyncStateStore
import kotlinx.coroutines.CoroutineScope
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.time.Clock

/**
 * ALL of the desktop's sync wiring (package Y's CommonSyncController). Build order (Y's notes):
 * settings → [deviceId] (clone guard, BEFORE the repository and the controller) → [controller] → repository
 * (onLocalChange = requestSoon) → `start()`; `onResume()` when the window gets focus or the computer wakes up.
 */
object DesktopSync {
    fun store(paths: DesktopPaths): SyncStateStore = DesktopSyncStateStore(paths.data.resolve("sync-state.json"))

    /** Hash of /etc/machine-id (the raw id never leaves the machine), or null when unreadable (then: keep the id). */
    fun fingerprint(machineId: Path = Paths.get("/etc/machine-id")): String? = runCatching {
        Files.readString(machineId).trim().takeIf { it.isNotEmpty() }?.let { DeviceIdentity.fingerprint("dosis-desktop", it) }
    }.onFailure { Log.w("machine_id_unreadable", it::class) }.getOrNull()

    /** This computer's sync identity: a copied home folder on another machine gets a new id and no sync state. */
    suspend fun deviceId(store: SyncStateStore, settings: SettingsStore, db: AppDatabase): String =
        CommonSyncController.resolveDeviceId(store, settings, db, fingerprint())

    fun controller(
        store: SyncStateStore,
        settings: SettingsStore,
        repo: () -> DosisRepository,
        reminders: () -> ReminderHost?,
        scope: CoroutineScope,
        isDebug: Boolean,
        clock: Clock,
    ): CommonSyncController = CommonSyncController(
        store = store, settings = settings, repo = repo, reminders = reminders, scope = scope, isDebug = isDebug, clock = clock,
    )
}
