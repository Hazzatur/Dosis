package com.hazzatur.dosis.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

@Composable
actual fun platformDynamicScheme(dark: Boolean): ColorScheme? = null

actual val platformHasDynamicColor: Boolean get() = false
