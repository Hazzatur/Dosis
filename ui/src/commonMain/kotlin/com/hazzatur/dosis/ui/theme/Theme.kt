package com.hazzatur.dosis.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ThemeMode
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

/** Accent presets. All produce schemes with AA contrast via Material's tonal palettes. */
val AccentPresets: List<Long> = listOf(
    0xFF00897BL, // teal
    0xFF1E88E5L, // blue
    0xFF3949ABL, // indigo
    0xFF8E24AAL, // purple
    0xFFD81B60L, // pink
    0xFFE53935L, // red
    0xFFF4511EL, // deep orange
    0xFFFFB300L, // amber
    0xFF7CB342L, // light green
    0xFF43A047L, // green
    0xFF00ACC1L, // cyan
    0xFF6D4C41L, // brown
    0xFF546E7AL, // blue grey
)

/**
 * Dose status colors are FIXED (not derived from the accent) so a red accent can never hide "overdue".
 * Each status also has an icon/label in the UI; color is never the only signal.
 */
@Immutable
data class StatusColors(
    val taken: Color,
    val skipped: Color,
    val due: Color,
    val overdue: Color,
    val unknown: Color,
    val upcoming: Color,
    val fever: Color,
)

private val LightStatus = StatusColors(
    taken = Color(0xFF2E7D32), skipped = Color(0xFF6D6D6D), due = Color(0xFF1565C0),
    overdue = Color(0xFFC62828), unknown = Color(0xFF8D6E00), upcoming = Color(0xFF5F6B7A), fever = Color(0xFFD84315),
)
private val DarkStatus = StatusColors(
    taken = Color(0xFF81C784), skipped = Color(0xFFB0B0B0), due = Color(0xFF90CAF9),
    overdue = Color(0xFFEF9A9A), unknown = Color(0xFFFFD54F), upcoming = Color(0xFFB0BEC5), fever = Color(0xFFFFAB91),
)

val LocalStatusColors = staticCompositionLocalOf { LightStatus }
val LocalIsOled = staticCompositionLocalOf { false }

/**
 * The system's own dynamic (wallpaper) color scheme, or null where there is none. Android: Material You on
 * API 31+ (same as v0.4); desktop and web: always null.
 */
@Composable
expect fun platformDynamicScheme(dark: Boolean): ColorScheme?

/** Whether [platformDynamicScheme] can ever return a scheme here (Settings shows the "dynamic color" switch). */
expect val platformHasDynamicColor: Boolean

@Composable
fun DosisTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.OLED -> true
    }
    val oled = settings.themeMode == ThemeMode.OLED
    // Wallpaper colors (Android 12+ only); null everywhere else, which falls back to the accent below.
    val platformScheme: ColorScheme? = if (settings.dynamicColor) platformDynamicScheme(dark) else null

    val base: ColorScheme = remember(settings.accentArgb, settings.dynamicColor, dark, oled, platformScheme) {
        if (platformScheme != null) {
            platformScheme
        } else {
            dynamicColorScheme(
                seedColor = Color(settings.accentArgb.toInt()),
                isDark = dark,
                isAmoled = oled,
                style = PaletteStyle.TonalSpot,
            )
        }
    }
    val scheme = if (oled) base.toOled() else if (!dark) base.toWhite() else base

    CompositionLocalProvider(
        LocalStatusColors provides if (dark) DarkStatus else LightStatus,
        LocalIsOled provides oled,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Pure black surfaces for OLED. Elevation disappears on black, so cards get an outline instead (see Cards). */
private fun ColorScheme.toOled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF1A1A1A),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF070707),
    surfaceContainer = Color(0xFF0C0C0C),
    surfaceContainerHigh = Color(0xFF141414),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    inverseOnSurface = Color.Black,
)

/** "White" theme: true white background, tinted containers kept for hierarchy. */
private fun ColorScheme.toWhite(): ColorScheme = copy(
    background = Color.White,
    surface = Color.White,
    surfaceContainerLowest = Color.White,
)
