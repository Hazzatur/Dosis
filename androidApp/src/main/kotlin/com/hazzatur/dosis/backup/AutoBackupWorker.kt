package com.hazzatur.dosis.backup

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.shared.importer.Backup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Optional daily backup into a folder the user picked (Storage Access Framework). Default OFF.
 * Writes `dosis-backup-YYYY-MM-DD.json` (same JSON as the manual export) and keeps the newest [KEEP] such files
 * there; any other file in the folder is never touched. Failures never notify: they show in Settings → Data.
 * Never logs content; errors are kept as short codes.
 */
class AutoBackupWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val status = FolderBackupStatus(ctx)
        val folder = runCatching { ctx.graph.settings.current().autoBackupFolder }.getOrNull()
        if (folder == null) {
            // Turned off in the meantime: nothing to do, and stop the schedule.
            cancel(ctx)
            return Result.success()
        }
        val tree = Uri.parse(folder)
        if (!FolderBackup.hasAccess(ctx, tree)) {
            status.failed(FolderBackupStatus.NO_ACCESS)
            return Result.success()
        }
        return try {
            val now = System.currentTimeMillis()
            val json = Backup.encode(Backup.from(ctx.graph.db, now))
            withContext(Dispatchers.IO) {
                FolderBackup.write(ctx, tree, FolderBackup.fileName(LocalDate.now()), json)
                FolderBackup.prune(ctx, tree, KEEP)
            }
            status.succeeded(now)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "folder backup failed: ${e::class.simpleName}")
            val code = when (e) {
                is FileNotFoundException -> FolderBackupStatus.FOLDER_MISSING
                is SecurityException -> FolderBackupStatus.NO_ACCESS
                else -> FolderBackupStatus.WRITE_FAILED
            }
            status.failed(code)
            if (code == FolderBackupStatus.WRITE_FAILED && runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        const val KEEP = 7
        private const val TAG = "Dosis"
        private const val PERIODIC = "auto-backup-folder"
        private const val NOW = "auto-backup-folder-now"

        /** Daily schedule (KEEP: calling it again never moves the next run). */
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS).build(),
            )
        }

        /** One backup right away (after picking a folder, or "Back up now"). */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<AutoBackupWorker>().build(),
            )
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(NOW)
        }
    }
}

/** DocumentsContract helpers (no androidx.documentfile dependency). Blocking IO. */
object FolderBackup {
    private val OUR_FILE = Regex("""dosis-backup-\d{4}-\d{2}-\d{2}\.json""")
    private const val MIME = "application/json"

    fun fileName(day: LocalDate) = "dosis-backup-$day.json"

    fun hasAccess(context: Context, tree: Uri): Boolean = runCatching {
        context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission && it.isReadPermission }
    }.getOrDefault(false)

    fun takeAccess(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    fun releaseAccess(context: Context, tree: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    /** The folder's name as the file manager shows it, or null. */
    fun displayName(context: Context, tree: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private data class Child(val documentId: String, val name: String)

    private fun children(context: Context, tree: Uri): List<Child> {
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cursor: Cursor = context.contentResolver.query(
            uri, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null,
        ) ?: throw FileNotFoundException("folder")
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    if (id != null && name != null && c.getString(2) != Document.MIME_TYPE_DIR) add(Child(id, name))
                }
            }
        }
    }

    /** Writes [text] as [name] in the folder, replacing a same-day file of ours. */
    fun write(context: Context, tree: Uri, name: String, text: String) {
        val resolver = context.contentResolver
        val existing = children(context, tree).firstOrNull { it.name == name }
        val doc = if (existing != null) {
            DocumentsContract.buildDocumentUriUsingTree(tree, existing.documentId)
        } else {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            DocumentsContract.createDocument(resolver, parent, MIME, name) ?: throw IOException("create")
        }
        val out = resolver.openOutputStream(doc, "wt") ?: throw IOException("open")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** Deletes our oldest daily files beyond [keep]. Only names matching `dosis-backup-YYYY-MM-DD.json`. */
    fun prune(context: Context, tree: Uri, keep: Int) {
        val ours = children(context, tree).filter { OUR_FILE.matches(it.name) }.sortedByDescending { it.name }
        ours.drop(keep).forEach { c ->
            runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, c.documentId))
            }
        }
    }
}

/** Last result of the folder backup, for the row in Settings → Data. Times and short codes only. */
class FolderBackupStatus(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("auto_backup_status", Context.MODE_PRIVATE)

    val lastSuccessAt: Long? get() = prefs.getLong(K_OK, 0L).takeIf { it > 0 }
    /** Error code of the last attempt, or null if it worked. */
    val lastError: String? get() = prefs.getString(K_ERR, null)

    fun succeeded(at: Long) = prefs.edit().putLong(K_OK, at).remove(K_ERR).apply()
    fun failed(code: String) = prefs.edit().putString(K_ERR, code).apply()
    fun clear() = prefs.edit().clear().apply()

    fun register(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun unregister(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    companion object {
        const val NO_ACCESS = "no_access"
        const val FOLDER_MISSING = "folder_missing"
        const val WRITE_FAILED = "write_failed"
        private const val K_OK = "last_success_at"
        private const val K_ERR = "last_error"
    }
}
