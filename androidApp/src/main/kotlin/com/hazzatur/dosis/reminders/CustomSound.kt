package com.hazzatur.dosis.reminders

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Custom reminder sound picked from a file (API 29+).
 *
 * A notification channel's sound is played by the system, which cannot read the app's SAF uri. So the file is
 * copied into the shared MediaStore (Notifications/Dosis, IS_NOTIFICATION = 1) and the resulting
 * `content://media/...` uri is what the channel uses. No storage permission is needed on API 29+ because the
 * app owns the row it inserts.
 *
 * The uri of the last file copied here is remembered in a small private preference, so [isMissing] can tell
 * "our file was deleted" apart from "a system sound this app is not allowed to read".
 */
object CustomSound {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val LONG_SOUND_MS = 30_000L

    private const val PREFS = "custom_sound"
    private const val KEY_OWNED_URI = "owned_uri"
    private val RELATIVE_DIR = Environment.DIRECTORY_NOTIFICATIONS + "/Dosis"

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 29

    sealed interface Result {
        data class Ok(val uri: Uri, val title: String, val durationMs: Long?) : Result
        data object TooLarge : Result
        data object NotAudio : Result
        data class Failed(val reason: String) : Result
    }

    /** Copies the picked [source] (a SAF uri) into MediaStore. Blocking IO: call off the main thread. */
    @RequiresApi(29)
    fun import(context: Context, source: Uri): Result {
        val cr = context.contentResolver
        var displayName: String? = null
        var size: Long? = null
        cr.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0 && !c.isNull(n)) displayName = c.getString(n)
                if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
            }
        }
        if ((size ?: 0L) > MAX_BYTES) return Result.TooLarge
        val name = sanitize(displayName ?: "dosis-sound")
        val mime = audioMime(cr.getType(source), name) ?: return Result.NotAudio
        val duration = durationOf(context, source)

        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        // Reuse a row this app already created for the same file (same name and size).
        findExisting(context, collection, name, size)?.let { existing ->
            remember(context, existing)
            return Result.Ok(existing, titleOf(name), duration)
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.TITLE, titleOf(name))
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.Audio.AudioColumns.IS_NOTIFICATION, 1)
            put(MediaStore.Audio.AudioColumns.IS_ALARM, 1)
            put(MediaStore.Audio.AudioColumns.IS_MUSIC, 0)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = try {
            cr.insert(collection, values)
        } catch (e: Exception) {
            return Result.Failed(e::class.simpleName ?: "insert")
        } ?: return Result.Failed("insert")

        try {
            var copied = 0L
            val input = cr.openInputStream(source) ?: throw IOException("cannot open source")
            input.use { inp ->
                (cr.openOutputStream(target, "w") ?: throw IOException("cannot open target")).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_BYTES) throw TooLargeException()
                        out.write(buf, 0, n)
                    }
                }
            }
            cr.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: TooLargeException) {
            runCatching { cr.delete(target, null, null) }
            return Result.TooLarge
        } catch (e: Exception) {
            runCatching { cr.delete(target, null, null) }
            return Result.Failed(e::class.simpleName ?: "copy")
        }
        remember(context, target)
        return Result.Ok(target, titleOf(name), duration)
    }

    /**
     * True only when [uriString] is definitely unplayable, so the channel would ring silently:
     *  - a file this app copied into MediaStore that can no longer be opened (deleted by the user or a cleaner);
     *  - a system (internal) sound whose row no longer exists.
     * Any other uri (settings defaults, other apps' media we may not read) is left alone: this app can't tell
     * "missing" from "not allowed", and resetting a working sound would be worse.
     * Never throws.
     */
    fun isMissing(context: Context, uriString: String): Boolean = try {
        val uri = Uri.parse(uriString)
        val ours = uriString == ownedUri(context)
        val internalMedia = uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY &&
            uri.pathSegments.firstOrNull() == "internal" // MediaStore.VOLUME_INTERNAL (API 29 constant)
        when {
            !ours && !internalMedia -> false
            else -> try {
                val fd = context.contentResolver.openFileDescriptor(uri, "r")
                if (fd == null) ours else { fd.close(); false }
            } catch (_: FileNotFoundException) {
                true
            } catch (_: Exception) {
                ours
            }
        }
    } catch (_: Exception) {
        false
    }

    private fun ownedUri(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OWNED_URI, null)

    private fun remember(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_OWNED_URI, uri.toString()).apply()
    }

    @RequiresApi(29)
    private fun findExisting(context: Context, collection: Uri, name: String, size: Long?): Uri? = runCatching {
        if (size == null) return@runCatching null
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(name, "$RELATIVE_DIR/"),
            null,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            while (c.moveToNext()) {
                if (c.getLong(sizeCol) == size) return@use Uri.withAppendedPath(collection, c.getLong(idCol).toString())
            }
            null
        }
    }.getOrNull()

    private fun durationOf(context: Context, uri: Uri): Long? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            r.release()
        }
    }.getOrNull()

    /** MediaStore's audio collection only takes audio/... types; some providers label ogg as application/ogg. */
    private fun audioMime(reported: String?, name: String): String? {
        val m = reported?.lowercase()
        if (m != null && m.startsWith("audio/")) return m
        if (m == "application/ogg") return "audio/ogg"
        val guess = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        return guess?.takeIf { it.startsWith("audio/") }
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120).ifBlank { "dosis-sound" }

    private fun titleOf(displayName: String): String = displayName.substringBeforeLast('.', displayName)

    private class TooLargeException : IOException()
}
