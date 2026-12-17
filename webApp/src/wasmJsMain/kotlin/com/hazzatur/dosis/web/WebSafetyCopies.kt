package com.hazzatur.dosis.web

import com.hazzatur.dosis.platform.SafetyCopies
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.platform.SafetyUndoTarget
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.importer.Backup
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock

/**
 * Safety copies ("copias de protección") as plain backup JSON files in the origin's private file system
 * (OPFS, directory [DIR]), next to the database; the newest [KEPT] are kept. Name: `<epoch ms>-<reason>.json`.
 * The undo target lives in localStorage. "Delete Dosis data from this browser" removes all of it.
 * v0.7 (plan §3, RT M4; same rule as Android's AutoBackup and the desktop): on the first list()/write(), the newest
 * version-1 copy (written by v0.6) is copied once to `<its time>-pinned-v06.json` (the shared UI labels it
 * `pinned_v06_copy`); rotation never counts or deletes it. Marker: [PIN_MARKER] in the same directory.
 */
class WebSafetyCopies(private val db: AppDatabase, private val clock: Clock) : SafetyCopies {
    companion object {
        const val DIR = "safety-copies"
        const val KEPT = 5
        private const val UNDO_KEY = "dosis.web.safetyUndo"
        private val NAME = Regex("""^(\d+)-([a-z0-9-]+)\.json$""")
        const val PINNED_V06 = "pinned-v06"
        private const val PIN_MARKER = "pinned-v06-done.txt"
    }

    private var pinChecked = false

    override val kept: Int get() = KEPT

    /** Stored as "<restoredAt>:<id>". */
    private data class Undo(val id: String, val restoredAt: Long)

    override suspend fun write(reason: String): SafetyCopy? = try {
        pinV06Copy()
        val at = clock.now().toEpochMilliseconds()
        val safeReason = reason.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }.ifEmpty { "other" }
        val name = "$at-$safeReason.json"
        Opfs.write(DIR, name, Backup.encode(Backup.from(db, at)))
        prune()
        SafetyCopy(id = name, at = at, reason = safeReason)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logError("safety_copy_failed", e)
        null
    }

    private suspend fun prune() {
        val all = list()
        val keep = (all.filter { it.reason != PINNED_V06 }.take(KEPT) + all.filter { it.reason == PINNED_V06 }).map { it.id }.toSet()
        val undo = undoId()
        for (name in Opfs.list(DIR)) {
            if (NAME.matches(name) && name !in keep && name != undo) runCatching { Opfs.remove(DIR, name) }
        }
    }

    override suspend fun list(): List<SafetyCopy> {
        pinV06Copy()
        return entries()
    }

    /**
     * Once per browser: copies the newest version-1 copy to `<same time>-pinned-v06.json`. Nothing to pin also sets the
     * marker; a failure leaves it unset (retried on the next call). Never throws; logs a code only.
     */
    private suspend fun pinV06Copy() {
        if (pinChecked) return
        try {
            val names = runCatching { Opfs.list(DIR) }.getOrDefault(emptyList())
            // No copies at all (fresh browser): nothing to pin and no folder to create; checked again next page load.
            if (names.isNotEmpty() && PIN_MARKER !in names) {
                val all = entries()
                if (all.none { it.reason == PINNED_V06 }) {
                    val newestV1 = all.firstOrNull { c -> runCatching { Backup.decode(Opfs.read(DIR, c.id)).version < 2 }.getOrDefault(false) }
                    if (newestV1 != null) Opfs.write(DIR, "${newestV1.at}-$PINNED_V06.json", Opfs.read(DIR, newestV1.id))
                }
                Opfs.write(DIR, PIN_MARKER, "1\n")
            }
            pinChecked = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logError("pin_v06_copy_failed", e)
        }
    }

    private suspend fun entries(): List<SafetyCopy> = runCatching { Opfs.list(DIR) }.getOrDefault(emptyList())
        .mapNotNull { name -> NAME.matchEntire(name)?.let { SafetyCopy(name, it.groupValues[1].toLong(), it.groupValues[2]) } }
        .sortedByDescending { it.at }

    override suspend fun read(copy: SafetyCopy): Backup = Backup.decode(Opfs.read(DIR, copy.id))

    override suspend fun markRestored(preRestore: SafetyCopy) {
        localStorageSet(UNDO_KEY, "${clock.now().toEpochMilliseconds()}:${preRestore.id}")
    }

    private fun undo(): Undo? {
        val v = localStorageGet(UNDO_KEY) ?: return null
        val at = v.substringBefore(':').toLongOrNull() ?: return null
        return Undo(v.substringAfter(':'), at)
    }
    private fun undoId(): String? = undo()?.id

    override suspend fun undoTarget(): SafetyUndoTarget? {
        val u = undo() ?: return null
        val copy = list().firstOrNull { it.id == u.id } ?: return null
        return SafetyUndoTarget(copy, u.restoredAt)
    }

    override suspend fun clearUndo() = localStorageRemove(UNDO_KEY)
}
