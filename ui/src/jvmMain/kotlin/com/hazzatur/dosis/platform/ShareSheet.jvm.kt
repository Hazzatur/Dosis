package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

// Owner: R. No share sheet on the desktop: "share" asks where to save the file and writes it owner-only (0600).

@Composable
actual fun rememberShareSheet(): ShareSheet = DesktopSaveSheet

object DesktopSaveSheet : ShareSheet {
    override val canShare: Boolean get() = false

    override fun shareText(text: String, chooserTitle: String) =
        shareFile("dosis.txt", "text/plain", text.encodeToByteArray(), chooserTitle)

    /** AWT save dialog (modal, on the UI thread), starting in the home folder; cancelling does nothing. */
    override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) {
        val dialog = FileDialog(null as Frame?, chooserTitle, FileDialog.SAVE)
        dialog.directory = System.getProperty("user.home")
        dialog.file = name
        dialog.isVisible = true
        val chosen = dialog.file ?: return
        writePrivate(File(dialog.directory, chosen), bytes)
    }

    /** Creates the file 0600 (never readable by others, even for a moment) and replaces its content. */
    fun writePrivate(target: File, bytes: ByteArray) {
        val path = target.toPath()
        val ownerOnly = PosixFilePermissions.fromString("rw-------")
        runCatching {
            if (Files.notExists(path)) Files.createFile(path, PosixFilePermissions.asFileAttribute(ownerOnly))
            else Files.setPosixFilePermissions(path, ownerOnly)
        } // Not a POSIX file system: the platform's defaults.
        Files.write(path, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
    }
}
