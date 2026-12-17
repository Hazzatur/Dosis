package com.hazzatur.dosis.platform

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.hazzatur.dosis.ui.report.ReportFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Owner: R. v0.4's ui/report/ReportFiles: ACTION_SEND chooser, files in cache/reports/ through the
// "<package>.files" FileProvider, deleted after an hour (cleaned whenever a share sheet is first shown).

@Composable
actual fun rememberShareSheet(): ShareSheet {
    val context = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ReportFiles.cleanup(context.applicationContext) } }
    return remember(context) { AndroidShareSheet(context) }
}

class AndroidShareSheet(private val context: Context) : ShareSheet {
    override val canShare: Boolean get() = true

    override fun shareText(text: String, chooserTitle: String) = ReportFiles.shareText(context, text, chooserTitle)

    /** Writes [bytes] to cache/reports/[name] (blocking, small files) and shares it read-only. */
    override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) {
        val f = ReportFiles.file(context, ReportFiles.safeName(name))
        f.writeBytes(bytes)
        ReportFiles.share(context, f, mimeType, chooserTitle)
    }
}
