package com.hazzatur.dosis.platform

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

// Owner: lead. v0.4 semantics (predictive back included).

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled = enabled, onBack = onBack)
