package com.hazzatur.dosis.ui.report

import androidx.compose.ui.window.DialogProperties

// decorFitsSystemWindows = false: draw behind the status bar too (systemBarsPadding in ReportDialog keeps content clear).
internal actual fun reportDialogProperties(): DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
