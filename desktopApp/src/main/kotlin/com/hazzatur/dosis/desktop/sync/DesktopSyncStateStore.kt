package com.hazzatur.dosis.desktop.sync

import com.hazzatur.dosis.desktop.PrivateFiles
import com.hazzatur.dosis.sync.SyncStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

/**
 * The sync state (server URL, token in plain text, cursors, status, clone-guard fingerprint) as one JSON file in the
 * data folder: 0600 from creation, replaced atomically (temp file + rename). Never logged, never in a backup.
 */
class DesktopSyncStateStore(private val file: Path) : SyncStateStore {
    override suspend fun read(): String? = withContext(Dispatchers.IO) {
        if (Files.isRegularFile(file)) Files.readString(file) else null
    }

    override suspend fun write(text: String?) = withContext(Dispatchers.IO) {
        if (text == null) {
            Files.deleteIfExists(file)
        } else {
            PrivateFiles.write(file, text.encodeToByteArray())
        }
        Unit
    }
}
