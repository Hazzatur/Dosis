package com.hazzatur.dosis.ui.meds

import androidx.compose.runtime.Composable
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.ed_n_h
import com.hazzatur.dosis.ui.res.ed_n_h_min
import com.hazzatur.dosis.ui.res.n_min
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// Leaves of ui/meds/PrnSheet.kt moved first (v0.5 L0) so today/calendar/meds can move in parallel.

/** As-needed doses are ad-hoc rows: "$medId@prn-<uuid>". They are not part of any schedule. */
fun isPrnDose(d: DoseEntity): Boolean = d.id.contains("@prn-")

/** Hours and minutes of [ms] (negative counts as 0). */
internal fun durationParts(ms: Long): Pair<Int, Int> {
    val totalMin = (ms / 60_000).coerceAtLeast(0)
    return (totalMin / 60).toInt() to (totalMin % 60).toInt()
}

/** "2 h 10 min" / "45 min". */
@Composable
fun durationText(ms: Long): String {
    val (h, m) = durationParts(ms)
    return when {
        h == 0 -> stringResource(Res.string.n_min, m)
        m == 0 -> stringResource(Res.string.ed_n_h, h)
        else -> stringResource(Res.string.ed_n_h_min, h, m)
    }
}

/** [durationText] outside composition (snackbars built in coroutines). */
suspend fun durationTextOf(ms: Long): String {
    val (h, m) = durationParts(ms)
    return when {
        h == 0 -> getString(Res.string.n_min, m)
        m == 0 -> getString(Res.string.ed_n_h, h)
        else -> getString(Res.string.ed_n_h_min, h, m)
    }
}
