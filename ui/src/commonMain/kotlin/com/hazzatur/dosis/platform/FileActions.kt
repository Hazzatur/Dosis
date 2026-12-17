package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable

/**
 * Open / save files through the platform's own picker. Android: Storage Access Framework launchers registered in
 * composition (they survive process death, like v0.4's); desktop: file dialog; web: <input type=file> / download.
 * Actuals: FileActions.android.kt (lead/A6), FileActions.jvm.kt (D), FileActions.wasmJs.kt (W).
 */

/** A file the user picked. [read] runs off the main thread and throws [FileTooLarge] past [maxBytes]. */
interface PickedFile {
    /** Display name when the platform knows it. */
    val name: String?
    suspend fun read(maxBytes: Long): ByteArray
}

/** Where the user chose to save. [write] replaces the content ("wt"). */
interface SaveTarget {
    suspend fun write(bytes: ByteArray)
}

class FileTooLarge : Exception("file too large")

fun interface OpenFileLauncher {
    fun launch()
}

fun interface SaveFileLauncher {
    fun launch(suggestedName: String)
}

/** Picker for one file of [mimeTypes]; [onPicked] gets null when the user cancelled. */
@Composable
expect fun rememberOpenFile(mimeTypes: List<String>, onPicked: (PickedFile?) -> Unit): OpenFileLauncher

/** "Save as" for a [mimeType] file; [onTarget] gets null when the user cancelled. */
@Composable
expect fun rememberSaveFile(mimeType: String, onTarget: (SaveTarget?) -> Unit): SaveFileLauncher
