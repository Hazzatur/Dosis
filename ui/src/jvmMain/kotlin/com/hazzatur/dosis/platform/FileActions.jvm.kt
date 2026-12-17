package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File

// Owner: D. AWT file dialogs (modal, on the UI thread), starting in the home folder. Cancelling = null.
// Saved files are owner-only (0600) from creation, like every file Dosis writes (DesktopSaveSheet.writePrivate).

private fun activeFrame(): Frame? = runCatching {
    KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
}.getOrNull()

private fun dialog(mode: Int, name: String? = null): File? {
    val d = FileDialog(activeFrame(), "Dosis", mode)
    d.directory = System.getProperty("user.home")
    if (name != null) d.file = name
    d.isVisible = true
    val file = d.file ?: return null
    return File(d.directory ?: System.getProperty("user.home"), file)
}

private class LocalPickedFile(private val file: File) : PickedFile {
    override val name: String? get() = file.name

    override suspend fun read(maxBytes: Long): ByteArray = withContext(Dispatchers.IO) {
        if (file.length() > maxBytes) throw FileTooLarge()
        file.inputStream().use { input ->
            val bytes = input.readNBytes((maxBytes + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            if (bytes.size > maxBytes) throw FileTooLarge()
            bytes
        }
    }
}

private class LocalSaveTarget(private val file: File) : SaveTarget {
    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) { DesktopSaveSheet.writePrivate(file, bytes) }
}

@Composable
actual fun rememberOpenFile(mimeTypes: List<String>, onPicked: (PickedFile?) -> Unit): OpenFileLauncher {
    val callback by rememberUpdatedState(onPicked)
    return remember {
        OpenFileLauncher {
            val f = runCatching { dialog(FileDialog.LOAD) }.getOrNull()
            callback(f?.takeIf { it.isFile }?.let(::LocalPickedFile))
        }
    }
}

@Composable
actual fun rememberSaveFile(mimeType: String, onTarget: (SaveTarget?) -> Unit): SaveFileLauncher {
    val callback by rememberUpdatedState(onTarget)
    return remember {
        SaveFileLauncher { suggestedName ->
            val f = runCatching { dialog(FileDialog.SAVE, suggestedName) }.getOrNull()
            callback(f?.let(::LocalSaveTarget))
        }
    }
}
