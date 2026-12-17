package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.platform.SafetyCopies
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.platform.SafetyUndoTarget
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Safety copies ("copias de protección") in `$data/safety/<yyyyMMdd-HHmmss>-<reason>.json`, the same names and JSON as
 * Android's data/AutoBackup: the newest [KEEP] are kept, plus the copy "Undo last restore" goes back to, plus the
 * pinned pre-v0.7 copy ([PINNED_V06], RT M4, same rule as Android): v0.6 can't read v0.7's (version 2) copies, so the
 * newest version-1 copy found on the first v0.7 use is kept forever as `<its time>-pinned-v06.json` (the shared UI
 * labels it `pinned_v06_copy`); rotation never counts or deletes it. Files are 0600 from creation and written
 * atomically. Never logs content.
 */
class DesktopSafetyCopies(
    private val dir: Path,
    /** The full backup JSON at the given time. */
    private val snapshot: suspend (Long) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) : SafetyCopies {
    private val mutex = Mutex()

    override val kept: Int get() = KEEP
    private val undoMarker: Path get() = dir.resolve(UNDO_MARKER)

    override suspend fun write(reason: String): SafetyCopy? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                // Before anything new is written (and rotated): keep the last pre-v0.7 copy.
                pinV06Copy()
                val now = clock()
                val json = snapshot(now)
                PrivateFiles.dir(dir)
                val stamp = format(now)
                val tag = sanitize(reason)
                var target = dir.resolve("$stamp-$tag.json")
                var n = 2
                while (Files.exists(target)) target = dir.resolve("$stamp-$tag-${n++}.json")
                PrivateFiles.write(target, json.encodeToByteArray())
                prune()
                entryOf(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("safety_copy_failed", e::class)
                null
            }
        }
    }

    /** Newest first, the pinned pre-v0.7 copy included. */
    override suspend fun list(): List<SafetyCopy> = withContext(Dispatchers.IO) {
        mutex.withLock { pinV06Copy() }
        entriesList()
    }

    /**
     * Once per install (marker file [PIN_MARKER]): copies the newest safety copy whose backup version is 1 (written by
     * v0.6 or older) to `<same time>-pinned-v06.json`. Nothing to pin (fresh install, no copies) also sets the marker.
     * Atomic and idempotent; a failure leaves the marker unset, so the next call retries. Never throws. Call under [mutex].
     */
    internal fun pinV06Copy() {
        try {
            val marker = dir.resolve(PIN_MARKER)
            if (Files.exists(marker)) return
            val all = if (Files.isDirectory(dir)) entriesList() else emptyList()
            if (all.none { it.reason == PINNED_V06 }) {
                val newestV1 = all.firstOrNull { c -> runCatching { decode(dir.resolve(c.id).readText(Charsets.UTF_8)).version < 2 }.getOrDefault(false) }
                if (newestV1 != null) {
                    val stamp = NAME.matchEntire(newestV1.id)!!.groupValues[1]
                    PrivateFiles.write(dir.resolve("$stamp-$PINNED_V06.json"), Files.readAllBytes(dir.resolve(newestV1.id)))
                }
            }
            PrivateFiles.dir(dir)
            PrivateFiles.write(marker, "1\n".encodeToByteArray())
        } catch (e: Throwable) {
            Log.w("pin_v06_copy_failed", e::class)
        }
    }

    override suspend fun read(copy: SafetyCopy): Backup = withContext(Dispatchers.IO) {
        decode(fileOf(copy).readText(Charsets.UTF_8))
    }

    override suspend fun markRestored(preRestore: SafetyCopy) = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { PrivateFiles.write(undoMarker, "${fileOf(preRestore).name}\n${clock()}\n".encodeToByteArray()) }
                .onFailure { Log.w("undo_marker_failed", it::class) }
            Unit
        }
    }

    override suspend fun undoTarget(): SafetyUndoTarget? = withContext(Dispatchers.IO) { undoTargetNow() }

    override suspend fun clearUndo() = withContext(Dispatchers.IO) {
        runCatching { Files.deleteIfExists(undoMarker) }
        Unit
    }

    private fun undoTargetNow(): SafetyUndoTarget? = runCatching {
        if (!undoMarker.isRegularFile()) return null
        val lines = undoMarker.readText().lines()
        val name = lines.getOrNull(0)?.trim().orEmpty()
        if (name.isEmpty() || name.contains('/')) return null
        val f = dir.resolve(name)
        val copy = entryOf(f) ?: return null
        SafetyUndoTarget(copy, lines.getOrNull(1)?.trim()?.toLongOrNull() ?: copy.at)
    }.getOrNull()

    private fun fileOf(copy: SafetyCopy): Path {
        require(!copy.id.contains('/') && NAME.matches(copy.id)) { "bad id" }
        val f = dir.resolve(copy.id)
        if (!f.isRegularFile()) throw java.io.FileNotFoundException("safety copy")
        return f
    }

    /** Newest first. Never throws. */
    private fun entries(): List<Pair<SafetyCopy, Int>> = runCatching {
        Files.list(dir).use { s -> s.toList() }
            .filter { it.isRegularFile() && it.name.endsWith(".json") }
            .mapNotNull { f -> entryOf(f)?.let { it to (NAME.matchEntire(f.name)?.groupValues?.get(3)?.toIntOrNull() ?: 1) } }
            .sortedWith(compareByDescending<Pair<SafetyCopy, Int>> { it.first.at }.thenByDescending { it.second })
    }.getOrDefault(emptyList())

    private fun entriesList(): List<SafetyCopy> = entries().map { it.first }

    private fun entryOf(f: Path): SafetyCopy? {
        if (!f.isRegularFile()) return null
        val m = NAME.matchEntire(f.name) ?: return null
        val at = runCatching {
            LocalDateTime.parse(m.groupValues[1], FORMAT).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrElse { Files.getLastModifiedTime(f).toMillis() }
        return SafetyCopy(id = f.name, at = at, reason = m.groupValues[2])
    }

    private fun prune() {
        runCatching {
            Files.list(dir).use { s -> s.toList() }.filter { it.name.startsWith(".tmp-") }.forEach { Files.deleteIfExists(it) }
        }
        val keepAlso = undoTargetNow()?.copy?.id
        entriesList().filter { it.reason != PINNED_V06 }.drop(KEEP).filter { it.id != keepAlso }.forEach { runCatching { Files.deleteIfExists(dir.resolve(it.id)) } }
    }

    private fun format(ms: Long): String = FORMAT.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    companion object {
        /** Same as Android's AutoBackup.KEEP. */
        const val KEEP = 5
        private const val UNDO_MARKER = "undo-last-restore.txt"

        /** Reason (file-name tag) of the pinned pre-v0.7 copy; the shared UI labels it `pinned_v06_copy`. */
        const val PINNED_V06 = "pinned-v06"
        private const val PIN_MARKER = "pinned-v06-done.txt"
        private val NAME = Regex("""(\d{8}-\d{6})-([a-z0-9-]+?)(?:-(\d+))?\.json""")
        private val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

        /** Backup JSON with or without a leading UTF-8 byte order mark. @throws if it isn't a backup. */
        fun decode(text: String): Backup = Backup.decode(text.removePrefix(CsvExport.BOM))

        private fun sanitize(reason: String): String =
            reason.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(32).ifEmpty { "backup" }
    }
}
