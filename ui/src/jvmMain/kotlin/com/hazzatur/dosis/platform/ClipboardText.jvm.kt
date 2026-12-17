package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

// Owner: D. AWT system clipboard (works on X11 and XWayland).

@Composable
actual fun rememberClipboardText(): ClipboardText = remember {
    ClipboardText {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
        }.getOrNull()
    }
}
