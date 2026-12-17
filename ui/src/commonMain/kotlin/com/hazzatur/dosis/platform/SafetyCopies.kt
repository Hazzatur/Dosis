package com.hazzatur.dosis.platform

import com.hazzatur.dosis.shared.importer.Backup

/**
 * Automatic safety copies ("copias de protección") written before a risky operation: restore, undo, replace,
 * first sync. Android: `AndroidSafetyCopies` over data/AutoBackup (files/auto-backups/, unchanged).
 */
interface SafetyCopies {
    /** How many automatic copies are kept (older ones are pruned); the Settings help text says this number. */
    val kept: Int get() = 5

    /** Writes a full backup now ([reason] e.g. "pre-restore", "pre-sync"); null if it failed. Never throws. */
    suspend fun write(reason: String): SafetyCopy?

    /** Newest first. */
    suspend fun list(): List<SafetyCopy>

    /** Reads one copy back. Throws on unreadable data (the caller shows an error). */
    suspend fun read(copy: SafetyCopy): Backup

    /** Remembers [preRestore] as the copy "Undo last restore" goes back to. */
    suspend fun markRestored(preRestore: SafetyCopy)

    suspend fun undoTarget(): SafetyUndoTarget?

    suspend fun clearUndo()
}

/** One safety copy. [id] is opaque to the UI (Android: the file name); [at] epoch ms; [reason] e.g. "pre-restore". */
data class SafetyCopy(val id: String, val at: Long, val reason: String)

/** The copy written just before the last restore, and when that restore happened. */
data class SafetyUndoTarget(val copy: SafetyCopy, val restoredAt: Long)
