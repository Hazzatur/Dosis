package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable

/**
 * Reads plain text from the clipboard (the "Paste connection code" button). Suspend because the browser's
 * clipboard is asynchronous. Actuals: ClipboardText.android.kt (S), ClipboardText.jvm.kt (D), ClipboardText.wasmJs.kt (W).
 */
fun interface ClipboardText {
    /** The clipboard's text, or null when it is empty, not text, or not readable. Never throws. */
    suspend fun read(): String?
}

@Composable
expect fun rememberClipboardText(): ClipboardText
