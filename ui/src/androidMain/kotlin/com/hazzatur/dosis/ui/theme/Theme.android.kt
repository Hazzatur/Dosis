package com.hazzatur.dosis.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun platformDynamicScheme(dark: Boolean): ColorScheme? {
    val context = LocalContext.current
    return remember(dark, context) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else null
    }
}

actual val platformHasDynamicColor: Boolean get() = Build.VERSION.SDK_INT >= 31
