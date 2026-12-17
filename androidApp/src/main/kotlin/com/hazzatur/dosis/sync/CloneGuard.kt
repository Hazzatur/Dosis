package com.hazzatur.dosis.sync

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import java.io.File
import kotlin.uuid.Uuid

/**
 * Decides this install's device id before the repository is built (called by AppGraph inside its
 * runBlocking). A copy of another phone (Google device-transfer, OEM clone tools) must not keep that
 * phone's id: sync keys records by (updatedAt, deviceId), so two live phones with one id can tie and
 * silently diverge forever.
 *
 * Two marker files hold the same random install id:
 *  - [NO_BACKUP_MARKER] in noBackupFilesDir: never copied by backup or transfer;
 *  - [TRANSFER_MARKER] in filesDir: copied by device-transfer along with the database and settings.
 *
 * See [decide] for the rules. Never throws: on any error the stored id is used unchanged.
 */
object CloneGuard {
    const val NO_BACKUP_MARKER = "dosis-install"
    const val TRANSFER_MARKER = "sync-install-seen"

    enum class Decision {
        /** This is the install that created the data (or a fresh / upgraded one): keep the id. */
        KEEP,
        /** Data was copied from another phone: give this one a new id and forget sync state. */
        CLONE,
    }

    /**
     * - no-backup marker present → KEEP (same install as before);
     * - missing, but the copied filesDir marker is there → CLONE (a v0.3+ phone's data was transferred);
     * - missing, but the sync DataStore holds a server/cursor/epoch → CLONE (a tool copied it although
     *   data_extraction_rules exclude it);
     * - otherwise (fresh install, or upgrade from v0.2 which never wrote markers or synced) → KEEP.
     *
     * Not detectable: a copy of a v0.2 phone (no markers, no sync state) and tools that also copy
     * no_backup/. Both phones then keep one id; harmless until both are connected to one server.
     */
    fun decide(noBackupMarker: Boolean, transferMarker: Boolean, syncStatePresent: Boolean): Decision = when {
        noBackupMarker -> Decision.KEEP
        transferMarker || syncStatePresent -> Decision.CLONE
        else -> Decision.KEEP
    }

    suspend fun resolveDeviceId(context: Context, settings: SettingsStore, db: AppDatabase): String {
        val stored = try {
            settings.deviceId()
        } catch (e: Exception) {
            Log.w(TAG, "device id unreadable (${e::class.simpleName})")
            // Not persisted: sync cannot work without settings anyway; reminders keep working.
            return Uuid.random().toString()
        }
        return try {
            val noBackup = File(context.noBackupFilesDir, NO_BACKUP_MARKER)
            val transfer = File(context.filesDir, TRANSFER_MARKER)
            val prefs = SyncPrefs.get(context)
            val decision = decide(noBackup.exists(), transfer.exists(), runCatching { prefs.hasSyncState() }.getOrDefault(false))
            val id = if (decision == Decision.CLONE) adoptAsNewDevice(context, settings, db, stored, prefs) else stored
            val installId = Uuid.random().toString()
            if (!noBackup.exists() || decision == Decision.CLONE) {
                noBackup.writeText(installId)
                transfer.writeText(installId)
            } else if (!transfer.exists()) {
                transfer.writeText(noBackup.readText())
            }
            id
        } catch (e: Exception) {
            Log.w(TAG, "clone check failed (${e::class.simpleName})")
            stored
        }
    }

    private suspend fun adoptAsNewDevice(context: Context, settings: SettingsStore, db: AppDatabase, oldId: String, prefs: SyncPrefs): String {
        // Before the id changes: rows written by the old id would otherwise count as "from another
        // device", which disables this one-time v0.1 adoption for good. Idempotent and a no-op once
        // the data has been exchanged (the usual case for a synced phone).
        runCatching { DosisRepository(db, oldId).adoptLegacyPlannedDoses() }
        val newId = settings.resetDeviceId()
        prefs.wipeAll()
        // v0.7 (plan §4.9): the copied phone's "don't ring for" choices belong to the old phone; a copy rings for everyone.
        // knownPeople is kept: it only decides which people get the "added on another device" notice.
        runCatching { settings.clearRingMuted() }
        TokenCipher().deleteKey()
        runCatching {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(SyncController.WORK_SOON)
            wm.cancelUniqueWork(SyncController.WORK_PERIODIC)
        }
        Log.i(TAG, "copied install detected: new device id, sync reset")
        return newId
    }

    private const val TAG = "DosisSync"
}
