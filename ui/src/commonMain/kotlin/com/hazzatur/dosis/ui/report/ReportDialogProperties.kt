package com.hazzatur.dosis.ui.report

import androidx.compose.ui.window.DialogProperties

/** Full-screen dialog properties (Android also draws behind the status bar, as v0.4: decorFitsSystemWindows = false). */
internal expect fun reportDialogProperties(): DialogProperties
