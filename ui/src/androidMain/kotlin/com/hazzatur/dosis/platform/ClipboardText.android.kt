package com.hazzatur.dosis.platform

import android.content.ClipboardManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

// Owner: S. Same read as v0.4's SyncSection.pasteCode().

@Composable
actual fun rememberClipboardText(): ClipboardText {
    val context = LocalContext.current
    return remember(context) {
        ClipboardText {
            runCatching {
                context.getSystemService(ClipboardManager::class.java)?.primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            }.getOrNull()
        }
    }
}
