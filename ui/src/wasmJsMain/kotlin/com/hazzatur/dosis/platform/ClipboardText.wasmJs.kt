@file:OptIn(ExperimentalWasmJsInterop::class)

package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.await
import kotlin.js.Promise

// Owner: W. navigator.clipboard.readText(): needs a user gesture (the "Paste" button) and may show the browser's
// own permission prompt. Any refusal or a missing API reads as "nothing to paste".

@Composable
actual fun rememberClipboardText(): ClipboardText = remember {
    ClipboardText {
        runCatching { jsReadClipboard().await<JsString?>()?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}

private fun jsReadClipboard(): Promise<JsString?> = js(
    "(navigator.clipboard && navigator.clipboard.readText) ? navigator.clipboard.readText().catch(() => null) : Promise.resolve(null)"
)
