package com.hazzatur.dosis.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.text.DoseUnits
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.state_due
import com.hazzatur.dosis.ui.res.state_not_logged
import com.hazzatur.dosis.ui.res.state_overdue
import com.hazzatur.dosis.ui.res.state_skipped
import com.hazzatur.dosis.ui.res.state_taken
import com.hazzatur.dosis.ui.res.state_unknown
import com.hazzatur.dosis.ui.res.state_upcoming
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.theme.LocalIsOled
import com.hazzatur.dosis.ui.theme.LocalStatusColors
import org.jetbrains.compose.resources.stringResource

// formatTime(Context, Long) (the alarm path's, frozen) lives in ui/src/androidMain/.../ui/common/Common.android.kt.

/** Follows the system 12/24-hour setting (Android: same text as formatTime(context, ms)). */
@Composable
fun timeText(epochMs: Long): String = dateTimeText.time(epochMs)

@Composable
fun DosisCard(modifier: Modifier = Modifier, containerColor: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val oled = LocalIsOled.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainerLow),
        border = if (oled) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun MedDot(argb: Long?, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(12.dp)
            .background(argb?.let { Color(it.toInt()) } ?: MaterialTheme.colorScheme.primary, CircleShape)
    )
}

data class StatusVisual(val icon: ImageVector, val color: Color, val label: String)

@Composable
fun statusVisual(state: DoseState): StatusVisual {
    val c = LocalStatusColors.current
    return when (state) {
        DoseState.TAKEN -> StatusVisual(DosisIcons.Filled.CheckCircle, c.taken, stringResource(Res.string.state_taken))
        DoseState.SKIPPED -> StatusVisual(DosisIcons.Filled.DoNotDisturbOn, c.skipped, stringResource(Res.string.state_skipped))
        DoseState.UNKNOWN -> StatusVisual(DosisIcons.Filled.HelpOutline, c.unknown, stringResource(Res.string.state_unknown))
        DoseState.DUE -> StatusVisual(DosisIcons.Filled.NotificationsActive, c.due, stringResource(Res.string.state_due))
        DoseState.OVERDUE -> StatusVisual(DosisIcons.Filled.Error, c.overdue, stringResource(Res.string.state_overdue))
        DoseState.NOT_LOGGED -> StatusVisual(DosisIcons.Filled.RadioButtonUnchecked, c.unknown, stringResource(Res.string.state_not_logged))
        DoseState.UPCOMING -> StatusVisual(DosisIcons.Filled.Schedule, c.upcoming, stringResource(Res.string.state_upcoming))
    }
}

@Composable
fun StatusIcon(state: DoseState, modifier: Modifier = Modifier) {
    val v = statusVisual(state)
    Icon(v.icon, contentDescription = v.label, tint = v.color, modifier = modifier)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 8.dp, bottom = 4.dp))
}

/** "2 tablets" / "2 tabletas": known units are pluralized and shown in the app's language (see [DoseUnits]). */
fun amountText(amount: Double, unit: String): String =
    DoseUnits.format(amount, unit, defaultLanguage())

/** The process's default language ("en", "es"); Android: java.util.Locale.getDefault().language, as in v0.4. */
internal expect fun defaultLanguage(): String
