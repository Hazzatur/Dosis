package com.hazzatur.dosis.data

import android.content.Context
import android.util.Log
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic safety backups (package C2), written before a risky operation: a restore, undoing a restore, the
 * first sync. Same JSON as the user's manual export, in `filesDir/auto-backups/<yyyyMMdd-HHmmss>-<reason>.json`
 * (excluded from cloud backup and device transfer, see data_extraction_rules.xml). The newest [KEEP] are kept,
 * plus the copy "Undo last restore" needs, plus the pinned pre-v0.7 copy ([PINNED_V06], RT M4): v0.6 can't read the
 * v0.7 (version 2) copies, so the newest version-1 copy found on the first v0.7 use is kept forever as
 * `<its time>-pinned-v06.json` (shown as `pinned_v06_copy`); rotation never deletes it.
 *
 * Never logs content; errors are reported by exception class only.
 */
class AutoBackup internal constructor(
    private val dirOf: () -> File,
    /** The full backup JSON at the given time. */
    private val snapshot: suspend (Long) -> String,
    private val warn: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, db: AppDatabase) : this(
        dirOf = { File(context.filesDir, DIR) },
        snapshot = { now -> Backup.encode(Backup.from(db, now)) },
        warn = { Log.w(TAG, it) },
    )

    /** One safety copy. [at] is when it was written (epoch ms, to the second); [reason] e.g. "pre-restore". */
    data class Entry(val file: File, val at: Long, val reason: String, internal val seq: Int = 1)

    /** The copy written just before the last restore, and when that restore happened. */
    data class UndoTarget(val entry: Entry, val restoredAt: Long)

    private val mutex = Mutex()
    private val pinLock = Any()
    private val dir: File get() = dirOf()
    private val undoMarker: File get() = File(dir, UNDO_MARKER)

    /**
     * Writes a full backup before a risky operation ([reason] e.g. "pre-restore", "pre-sync"); null if it failed.
     * Atomic (temp file + rename): a copy in the folder is always complete. Never throws (except cancellation).
     */
    suspend fun write(reason: String): File? = withContext(Dispatchers.IO) {
        mutex.withLock {
            // Before anything new is written (and rotated): keep the last pre-v0.7 copy.
            pinV06Copy()
            try {
                val now = clock()
                val json = snapshot(now)
                val d = dir.apply { mkdirs() }
                val stamp = nameFormat().format(Date(now))
                val tag = sanitize(reason)
                var target = File(d, "$stamp-$tag.json")
                var n = 2
                while (target.exists()) target = File(d, "$stamp-$tag-${n++}.json")
                val tmp = File(d, "$TMP_PREFIX${target.name}")
                FileOutputStream(tmp).use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    error("rename failed")
                }
                prune()
                target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                warn("safety backup failed: ${e::class.simpleName}")
                null
            }
        }
    }

    /** Safety copies, newest first (the pinned pre-v0.7 copy included). Never throws. */
    fun list(): List<Entry> = runCatching {
        pinV06Copy()
        entries()
    }.getOrDefault(emptyList())

    private fun entries(): List<Entry> = runCatching {
        (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".json") && !it.name.startsWith(TMP_PREFIX) }
            .mapNotNull(::entryOf)
            .sortedWith(compareByDescending<Entry> { it.at }.thenByDescending { it.seq })
    }.getOrDefault(emptyList())

    /** Reads a safety copy. @throws on unreadable / unsupported content. Blocking IO. */
    fun read(file: File): Backup = decode(file.readText(Charsets.UTF_8))

    /** Remember [preRestore] as the copy "Undo last restore" goes back to. */
    suspend fun markRestored(preRestore: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { undoMarker.writeText("${preRestore.name}\n${clock()}\n") }
                .onFailure { warn("undo marker failed: ${it::class.simpleName}") }
        }
    }

    /** What "Undo last restore" would go back to, or null if there is nothing to undo. Never throws. */
    fun undoTarget(): UndoTarget? = runCatching {
        val m = undoMarker
        if (!m.isFile) return null
        val lines = m.readLines()
        val f = File(dir, lines.getOrNull(0)?.trim().orEmpty())
        if (lines.isEmpty() || f.parentFile != dir || !f.isFile) return null
        val restoredAt = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: f.lastModified()
        entryOf(f)?.let { UndoTarget(it, restoredAt) }
    }.getOrNull()

    fun clearUndo() {
        runCatching { undoMarker.delete() }
    }

    /**
     * Keep the newest [KEEP] copies, the undo target and the pinned pre-v0.7 copy (not counted); remove leftovers of
     * interrupted writes. Under [mutex].
     */
    private fun prune() {
        val files = dir.listFiles() ?: return
        files.filter { it.name.startsWith(TMP_PREFIX) }.forEach { it.delete() }
        val keepAlso = undoTarget()?.entry?.file?.name
        entries().filter { it.reason != PINNED_V06 }.drop(KEEP).filter { it.file.name != keepAlso }.forEach { it.file.delete() }
    }

    /**
     * Once per install (marker file [PIN_MARKER]): copies the newest safety copy whose backup version is 1 (written by
     * v0.6 or older) to `<same time>-pinned-v06.json`. Nothing to pin (fresh install, no copies) also sets the marker.
     * Atomic (temp file + rename) and idempotent; a failure leaves the marker unset, so the next call retries.
     * Never throws; logs the exception class only.
     */
    internal fun pinV06Copy() {
        synchronized(pinLock) {
            try {
                val d = dir
                val marker = File(d, PIN_MARKER)
                if (marker.exists()) return
                val all = entries()
                if (all.none { it.reason == PINNED_V06 }) {
                    val newestV1 = all.firstOrNull { e -> runCatching { versionOf(e.file) < 2 }.getOrDefault(false) }
                    if (newestV1 != null) {
                        val stamp = nameFormat().format(Date(newestV1.at))
                        val target = File(d, "$stamp-$PINNED_V06.json")
                        val tmp = File(d, "$TMP_PREFIX${target.name}")
                        newestV1.file.inputStream().use { input ->
                            FileOutputStream(tmp).use { out ->
                                input.copyTo(out)
                                out.fd.sync()
                            }
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.delete()
                            error("rename failed")
                        }
                    }
                }
                d.mkdirs()
                marker.writeText("1\n")
            } catch (e: Throwable) {
                warn("pin v0.6 copy failed: ${e::class.simpleName}")
            }
        }
    }

    /** The backup format version of a copy (decoded fully: a copy is a complete backup). @throws on unreadable files. */
    private fun versionOf(f: File): Int = read(f).version

    private fun entryOf(f: File): Entry? {
        val m = NAME.matchEntire(f.name) ?: return null
        val at = runCatching { nameFormat().parse(m.groupValues[1])?.time }.getOrNull() ?: f.lastModified()
        return Entry(f, at, m.groupValues[2], m.groupValues[3].toIntOrNull() ?: 1)
    }

    companion object {
        const val DIR = "auto-backups"
        const val KEEP = 5
        /** Reason (file-name tag) of the pinned pre-v0.7 copy; the shared UI labels it `pinned_v06_copy`. */
        const val PINNED_V06 = "pinned-v06"
        private const val PIN_MARKER = "pinned-v06-done.txt"
        private const val TAG = "Dosis"
        private const val TMP_PREFIX = ".tmp-"
        private const val UNDO_MARKER = "undo-last-restore.txt"
        private val NAME = Regex("""(\d{8}-\d{6})-([a-z0-9-]+?)(?:-(\d+))?\.json""")

        /**
         * Decodes backup JSON text, with or without a leading UTF-8 byte order mark (some editors and cloud
         * folders add one). Used for safety copies and for files the user picks. @throws if it isn't a backup.
         */
        fun decode(text: String): Backup = Backup.decode(text.removePrefix(CsvExport.BOM))

        private fun nameFormat() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)

        private fun sanitize(reason: String): String =
            reason.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(32).ifEmpty { "backup" }
    }
}
