package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable

/**
 * The platform's share sheet. Android: ACTION_SEND chooser (files through the app's FileProvider, cache/reports/);
 * desktop/web: no share sheet ([canShare] false; the UI offers "Save" instead).
 * Actuals: ShareSheet.android.kt (R), ShareSheet.jvm.kt (D), ShareSheet.wasmJs.kt (W).
 */
interface ShareSheet {
    val canShare: Boolean
    fun shareText(text: String, chooserTitle: String)
    fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String)
}

@Composable
expect fun rememberShareSheet(): ShareSheet

/** For platforms without a share sheet. */
object NoShareSheet : ShareSheet {
    override val canShare: Boolean get() = false
    override fun shareText(text: String, chooserTitle: String) {}
    override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) {}
}
