package com.hazzatur.dosis.platform

import com.hazzatur.dosis.data.AutoBackup
import com.hazzatur.dosis.shared.importer.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// Owner: lead (A6). data/AutoBackup unchanged (files/auto-backups/); SafetyCopy.id is the file name.
class AndroidSafetyCopies(private val auto: AutoBackup) : SafetyCopies {
    private val known = ConcurrentHashMap<String, File>()

    override val kept: Int get() = AutoBackup.KEEP

    private fun AutoBackup.Entry.toCopy(): SafetyCopy {
        known[file.name] = file
        return SafetyCopy(id = file.name, at = at, reason = reason)
    }

    private fun fileOf(copy: SafetyCopy): File =
        known[copy.id] ?: auto.list().firstOrNull { it.file.name == copy.id }?.file ?: throw java.io.FileNotFoundException("safety copy")

    override suspend fun write(reason: String): SafetyCopy? {
        val f = auto.write(reason) ?: return null
        known[f.name] = f
        return withContext(Dispatchers.IO) { auto.list().firstOrNull { it.file == f }?.toCopy() }
            ?: SafetyCopy(id = f.name, at = f.lastModified(), reason = reason)
    }

    override suspend fun list(): List<SafetyCopy> = withContext(Dispatchers.IO) { auto.list().map { it.toCopy() } }

    override suspend fun read(copy: SafetyCopy): Backup = withContext(Dispatchers.IO) { auto.read(fileOf(copy)) }

    override suspend fun markRestored(preRestore: SafetyCopy) {
        auto.markRestored(withContext(Dispatchers.IO) { fileOf(preRestore) })
    }

    override suspend fun undoTarget(): SafetyUndoTarget? = withContext(Dispatchers.IO) {
        auto.undoTarget()?.let { SafetyUndoTarget(it.entry.toCopy(), it.restoredAt) }
    }

    override suspend fun clearUndo() = withContext(Dispatchers.IO) { auto.clearUndo() }
}
