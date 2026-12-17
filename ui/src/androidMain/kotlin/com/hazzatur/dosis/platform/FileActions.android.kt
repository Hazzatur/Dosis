package com.hazzatur.dosis.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

// Owner: lead (A6). Storage Access Framework, exactly the v0.4 contracts (OpenDocument / CreateDocument(mime)).

@Composable
actual fun rememberOpenFile(mimeTypes: List<String>, onPicked: (PickedFile?) -> Unit): OpenFileLauncher {
    val app = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        callback(uri?.let { AndroidPickedFile(app, it) })
    }
    val types = remember(mimeTypes) { mimeTypes.toTypedArray() }
    return remember(launcher, types) { OpenFileLauncher { launcher.launch(types) } }
}

@Composable
actual fun rememberSaveFile(mimeType: String, onTarget: (SaveTarget?) -> Unit): SaveFileLauncher {
    val app = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(onTarget)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        callback(uri?.let { AndroidSaveTarget(app, it) })
    }
    return remember(launcher) { SaveFileLauncher { name -> launcher.launch(name) } }
}

/** A picked content:// document. */
class AndroidPickedFile(private val context: Context, val uri: Uri) : PickedFile {
    override val name: String? by lazy {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    override suspend fun read(maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw FileTooLarge()
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("no stream")
    }
}

/** A content:// document created by the user; writes truncate ("wt"). */
class AndroidSaveTarget(private val context: Context, val uri: Uri) : SaveTarget {
    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")
        out.use { it.write(bytes) }
    }
}
