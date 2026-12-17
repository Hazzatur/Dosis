package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.ed_choose
import com.hazzatur.dosis.ui.res.ed_next_dose_date
import com.hazzatur.dosis.ui.res.ed_next_dose_time
import com.hazzatur.dosis.ui.res.ed_resume
import com.hazzatur.dosis.ui.res.ed_resume_body
import com.hazzatur.dosis.ui.res.ed_resume_title
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

// ---------- date/time helpers (Material DatePicker works in UTC midnight millis) ----------

private const val DAY_MS = 86_400_000L

internal fun LocalDate.toUtcMillis(): Long = toEpochDays() * DAY_MS
internal fun utcMillisToLocalDate(ms: Long): LocalDate = LocalDate.fromEpochDays(ms.floorDiv(DAY_MS))

internal fun msOf(date: LocalDate, time: LocalTime, zone: TimeZone): Long =
    LocalDateTime(date, time).toInstant(zone).toEpochMilliseconds()
internal fun dateOf(ms: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date
internal fun timeOf(ms: Long, zone: TimeZone): LocalTime =
    Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).time.let { LocalTime(it.hour, it.minute) }

/** The next whole hour from now (a sensible default for "start at…" / "next dose"). */
internal fun nextRoundHour(nowMs: Long, zone: TimeZone): LocalDateTime {
    val t = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone)
    return if (t.hour == 23) LocalDateTime(t.date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
    else LocalDateTime(t.date, LocalTime(t.hour + 1, 0))
}

/** Now, today and the next round hour from the host's clock and zone. */
internal fun AppServices.nowMs(): Long = clock.now().toEpochMilliseconds()
internal fun AppServices.today(): LocalDate = dateOf(nowMs(), zone)
internal fun AppServices.nextRoundHour(): LocalDateTime = nextRoundHour(nowMs(), zone)

/** Localized medium date ("Dec 14, 2026" / "14 dic 2026"). */
@Composable
internal fun dateLabel(d: LocalDate): String = dateTimeText.dateMedium(d)

/** A wall-clock time in the user's 12/24 h format. */
@Composable
internal fun timeLabel(t: LocalTime): String = dateTimeText.time(t)

/** "Sat 12 Dec 14:00" (localized). */
@Composable
internal fun dayTimeLabel(ms: Long): String {
    val dt = dateTimeText
    return dt.shortDay(dateOf(ms, LocalServices.current.zone)) + " " + dt.time(ms)
}

/** Parses "2,5" or "2.5". */
internal fun parseDecimal(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

internal fun parsePositiveInt(s: String): Int? = s.trim().toIntOrNull()?.takeIf { it > 0 }

// ---------- dialogs ----------

@OptIn(ExperimentalMaterial3Api::class)
private class MinDate(val min: LocalDate?) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long): Boolean = min == null || utcMillisToLocalDate(utcTimeMillis) >= min
    override fun isSelectableYear(year: Int): Boolean = min == null || year >= min.year
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatePickDialog(
    initial: LocalDate?,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
    minDate: LocalDate? = null,
) {
    val selectable = remember(minDate) { MinDate(minDate) }
    val state = rememberDatePickerState(initialSelectedDateMillis = initial?.toUtcMillis(), selectableDates = selectable)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let { onPick(utcMillisToLocalDate(it)) } },
            ) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    ) {
        DatePicker(state = state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimePickDialog(
    initial: LocalTime,
    title: String?,
    onDismiss: () -> Unit,
    onPick: (LocalTime) -> Unit,
) {
    val is24 = dateTimeText.is24Hour
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = is24)
    // The clock dial does not fit at very large font sizes: fall back to the keyboard input.
    val large = LocalDensity.current.fontScale > 1.3f
    AlertDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it) } },
        text = { if (large) TimeInput(state = state) else TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(LocalTime(state.hour, state.minute)) }) { Text(stringResource(Res.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** A labelled button that shows a picked value (or "Choose…") and opens a picker. */
@Composable
internal fun PickerButton(
    label: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    val choose = stringResource(Res.string.ed_choose)
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp).semantics { contentDescription = "$label: ${value ?: choose}" },
        border = BorderStroke(1.dp, if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value ?: choose, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Date + time picking in one flow: a "Next dose" style instant. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateTimePickers(
    date: LocalDate?,
    time: LocalTime?,
    dateLabelText: String,
    timeLabelText: String,
    onDate: (LocalDate) -> Unit,
    onTime: (LocalTime) -> Unit,
    isError: Boolean = false,
    minDate: LocalDate? = null,
) {
    val s = LocalServices.current
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PickerButton(dateLabelText, date?.let { dateLabel(it) }, onClick = { pickDate = true }, isError = isError && date == null)
        PickerButton(timeLabelText, time?.let { timeLabel(it) }, onClick = { pickTime = true }, isError = isError && time == null)
    }
    if (pickDate) DatePickDialog(date ?: s.today(), onDismiss = { pickDate = false }, onPick = { onDate(it); pickDate = false }, minDate = minDate)
    if (pickTime) TimePickDialog(time ?: s.nextRoundHour().time, null, onDismiss = { pickTime = false }, onPick = { onTime(it); pickTime = false })
}

/** Resume a stopped course: the user says when the next dose is; nothing between the stop and then is generated. */
@Composable
internal fun ResumeDialog(med: MedicationEntity, onDismiss: () -> Unit, onResume: (Long) -> Unit) {
    val s = LocalServices.current
    val start = remember { s.nextRoundHour() }
    var date by remember { mutableStateOf<LocalDate?>(start.date) }
    var time by remember { mutableStateOf<LocalTime?>(start.time) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.ed_resume_title, med.name)) },
        text = {
            Column {
                Text(stringResource(Res.string.ed_resume_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.heightIn(min = 12.dp))
                DateTimePickers(
                    date, time,
                    stringResource(Res.string.ed_next_dose_date), stringResource(Res.string.ed_next_dose_time),
                    onDate = { date = it }, onTime = { time = it }, minDate = s.today(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = date != null && time != null, onClick = { onResume(msOf(date!!, time!!, s.zone)) }) {
                Text(stringResource(Res.string.ed_resume))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** 10 medicine colors, kept away from the fixed status colors (green/red/blue). */
internal val MedSwatches: List<Long> = listOf(
    0xFF00897BL, // teal
    0xFF3949ABL, // indigo
    0xFF8E24AAL, // purple
    0xFFD81B60L, // pink
    0xFFF4511EL, // orange
    0xFFFFB300L, // amber
    0xFF00ACC1L, // cyan
    0xFF6D4C41L, // brown
    0xFF546E7AL, // grey
    0xFF9E9D24L, // olive
)
