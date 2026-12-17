package com.hazzatur.dosis.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.MedDot
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.common.PersonFilterChips
import com.hazzatur.dosis.ui.common.StatusIcon
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.common.statusVisual
import com.hazzatur.dosis.ui.common.timeText
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.meds.isPrnDose
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cal_day
import com.hazzatur.dosis.ui.res.cal_day_desc
import com.hazzatur.dosis.ui.res.cal_month
import com.hazzatur.dosis.ui.res.cal_next
import com.hazzatur.dosis.ui.res.cal_nothing
import com.hazzatur.dosis.ui.res.cal_prev
import com.hazzatur.dosis.ui.res.cal_today
import com.hazzatur.dosis.ui.res.cal_week
import com.hazzatur.dosis.ui.res.cal_year
import com.hazzatur.dosis.ui.res.ed_cal_prn_count
import com.hazzatur.dosis.ui.res.ed_cal_prn_label
import com.hazzatur.dosis.ui.res.legend_all_taken
import com.hazzatur.dosis.ui.res.legend_none_taken
import com.hazzatur.dosis.ui.res.legend_partial
import com.hazzatur.dosis.ui.res.legend_planned
import com.hazzatur.dosis.ui.text.DateTimeText
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.theme.LocalStatusColors
import com.hazzatur.dosis.ui.theme.StatusColors
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlinx.datetime.yearMonth
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The ViewModel MainActivity / DosisRoot get by default, starting on the UI locale's first day of the week. */
@Composable
private fun defaultCalendarViewModel(): CalendarViewModel {
    val services = LocalServices.current
    val weekStart = dateTimeText.firstDayOfWeek
    return viewModel { CalendarViewModel(services, weekStart) }
}

@Composable
fun CalendarScreen(contentPadding: PaddingValues, vm: CalendarViewModel = defaultCalendarViewModel()) {
    val mode by vm.mode.collectAsState()
    val data by vm.data.collectAsState()
    val dt = dateTimeText
    // Follows the UI locale live (es-MX/en-US start on Sunday, es-ES on Monday): the ViewModel outlives a locale change.
    val weekStart = dt.firstDayOfWeek
    LaunchedEffect(weekStart) { vm.setWeekStart(weekStart) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding())
            .padding(horizontal = 12.dp),
    ) {
        val modes = listOf(CalMode.DAY to Res.string.cal_day, CalMode.WEEK to Res.string.cal_week, CalMode.MONTH to Res.string.cal_month, CalMode.YEAR to Res.string.cal_year)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            modes.forEachIndexed { i, (m, label) ->
                SegmentedButton(selected = mode == m, onClick = { vm.setMode(m) }, shape = SegmentedButtonDefaults.itemShape(i, modes.size)) {
                    Text(stringResource(label), maxLines = 1)
                }
            }
        }
        val d = data ?: return@Column
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            IconButton(onClick = { vm.step(-1) }) { Icon(DosisIcons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(Res.string.cal_prev)) }
            Text(title(d, dt), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { vm.step(1) }) { Icon(DosisIcons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(Res.string.cal_next)) }
        }
        TextButton(onClick = vm::today, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(Res.string.cal_today)) }
        // v0.7 (SHOULD): the same remembered filter as Today; hidden with one person and no groups. In Everyone the
        // month / year colours show the worst status of any person (CalendarViewModel.worstKind).
        if (d.people.showFilterRow) {
            PersonFilterChips(d.filter, d.people.visible, d.people::groupsOf, onChange = { vm.setFilter(it) }, modifier = Modifier.padding(bottom = 4.dp))
        }
        Box(Modifier.weight(1f)) {
            when (d.mode) {
                CalMode.DAY -> DayView(d)
                CalMode.WEEK -> WeekView(d, d.weekStart) { vm.goTo(it, CalMode.DAY) }
                CalMode.MONTH -> MonthView(d) { vm.goTo(it, CalMode.DAY) }
                CalMode.YEAR -> YearView(d, d.weekStart) { vm.goTo(it, CalMode.MONTH) }
            }
        }
        Legend()
    }
}

internal fun title(d: CalendarData, dt: DateTimeText): String = when (d.mode) {
    CalMode.DAY -> dt.dateFull(d.anchor).replaceFirstChar { it.uppercase() }
    CalMode.WEEK -> dt.dateMedium(d.from) + " – " + dt.dateMedium(d.toExclusive.minus(1, DateTimeUnit.DAY))
    CalMode.MONTH -> dt.monthFull(d.anchor.month).replaceFirstChar { it.uppercase() } + " " + d.anchor.year
    CalMode.YEAR -> d.anchor.year.toString()
}

@Composable
private fun today(): LocalDate = LocalServices.current.let { it.clock.todayIn(it.zone) }

@Composable
private fun dayKindColor(kind: DayKind, s: StatusColors): Color = when (kind) {
    DayKind.NONE -> Color.Transparent
    DayKind.PLANNED -> MaterialTheme.colorScheme.surfaceContainerHighest
    DayKind.ALL_TAKEN -> s.taken
    DayKind.PARTIAL -> s.unknown
    DayKind.NONE_TAKEN -> s.overdue
}

/** Temperature text for the Day view: the same as the Vitals screen. */
internal fun calendarTempText(v: VitalEntity, unit: TempUnit): String? = com.hazzatur.dosis.ui.vitals.Temp.display(v, unit)

// ---------------- Day ----------------

private sealed interface DayEntry { val at: Long }
private data class DoseEntryUi(val dose: DoseEntity, val state: DoseState) : DayEntry { override val at = dose.plannedAt }
private data class VitalEntryUi(val v: VitalEntity) : DayEntry { override val at = v.takenAt }

@Composable
private fun DayView(d: CalendarData) {
    val settings by LocalServices.current.settings.flow.collectAsState(initial = AppSettings())
    // Same-time entries are listed person by person (UX 2.4: the day view lists by person).
    fun personOf(e: DayEntry): String? = when (e) {
        is DoseEntryUi -> d.meds[e.dose.medicationId]?.personId
        is VitalEntryUi -> e.v.personId
    }
    val entries: List<DayEntry> = (d.doses.map { DoseEntryUi(it.first, it.second) } + d.vitals.map { VitalEntryUi(it) })
        .sortedWith(compareBy({ it.at }, { d.people.order(personOf(it)) }))
    val multiple = d.people.multiple
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        d.appointments.forEach { a ->
            DosisCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(DosisIcons.Filled.Event, null)
                    Spacer(Modifier.width(8.dp))
                    Text(a.title + (a.time?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        if (entries.isEmpty() && d.appointments.isEmpty()) Text(stringResource(Res.string.cal_nothing), modifier = Modifier.padding(16.dp))
        entries.groupBy { it.at }.forEach { (at, list) ->
            Row {
                Text(timeText(at), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp).padding(top = 12.dp))
                DosisCard(Modifier.weight(1f)) {
                    list.forEach { e ->
                        when (e) {
                            is DoseEntryUi -> {
                                val med = d.meds[e.dose.medicationId]
                                val v = statusVisual(e.state)
                                val prn = isPrnDose(e.dose)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                    if (multiple) {
                                        PersonBadge(d.people.person(med?.personId), d.people.everyone, showText = false)
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    MedDot(med?.colorArgb)
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(med?.name ?: "?", style = MaterialTheme.typography.bodyLarge)
                                        if (med != null) Text(amountText(DoseLogic.amountOf(e.dose, med), DoseLogic.unitOf(e.dose, med)), style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (prn) {
                                        PrnGlyph(Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(Res.string.ed_cal_prn_label), style = MaterialTheme.typography.labelMedium, color = v.color)
                                    } else {
                                        StatusIcon(e.state, Modifier.size(20.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (e.state == DoseState.TAKEN && e.dose.actualAt != null) timeText(e.dose.actualAt!!) else v.label,
                                            style = MaterialTheme.typography.labelMedium, color = v.color,
                                        )
                                    }
                                }
                            }
                            is VitalEntryUi -> Row(verticalAlignment = Alignment.CenterVertically) {
                                if (multiple) {
                                    PersonBadge(d.people.person(e.v.personId), d.people.everyone, showText = false)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Icon(DosisIcons.Filled.Thermostat, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    listOfNotNull(
                                        calendarTempText(e.v, settings.tempUnit),
                                        if (e.v.systolic != null) "${e.v.systolic}/${e.v.diastolic ?: "?"}" else null,
                                        e.v.pulse?.let { "♥ $it" },
                                        e.v.spo2?.let { "SpO₂ $it%" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Week: medicines × days ----------------

@Composable
private fun WeekView(d: CalendarData, weekStart: DayOfWeek, onDay: (LocalDate) -> Unit) {
    val dt = dateTimeText
    val days = (0 until 7).map { d.from.plus(it, DateTimeUnit.DAY) }
    val zone = LocalServices.current.zone
    val medIds = d.doses.map { it.first.medicationId }.distinct()
        .sortedWith(compareBy({ d.people.order(d.meds[it]?.personId) }, { d.meds[it]?.name?.lowercase() }))
    val today = today()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row {
            Spacer(Modifier.width(112.dp))
            days.forEach { day ->
                Column(
                    Modifier.weight(1f).clickable { onDay(day) }
                        .then(if (day == today) Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)) else Modifier)
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(dt.weekdayShort(day.dayOfWeek), style = MaterialTheme.typography.labelSmall)
                    Text(day.day.toString(), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        if (medIds.isEmpty()) Text(stringResource(Res.string.cal_nothing), modifier = Modifier.padding(16.dp))
        medIds.forEach { medId ->
            val med = d.meds[medId]
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(112.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (d.people.multiple) {
                        PersonBadge(d.people.person(med?.personId), d.people.everyone, showText = false)
                        Spacer(Modifier.width(4.dp))
                    }
                    MedDot(med?.colorArgb)
                    Spacer(Modifier.width(4.dp))
                    Text(med?.name ?: "?", style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                days.forEach { day ->
                    val all = d.doses.filter { it.first.medicationId == medId && dayOf(it.first.plannedAt, zone) == day }
                    val items = all.filterNot { isPrnDose(it.first) }
                    val prnCount = all.size - items.size
                    Column(Modifier.weight(1f).clickable { onDay(day) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        items.forEach { (_, state) -> StatusIcon(state, Modifier.size(16.dp)) }
                        if (prnCount > 0) PrnCount(prnCount)
                    }
                }
            }
        }
    }
}

// ---------------- Month ----------------

@Composable
private fun MonthView(d: CalendarData, onDay: (LocalDate) -> Unit) {
    val s = LocalStatusColors.current
    val today = today()
    val dt = dateTimeText
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row {
            (0 until 7).forEach { i ->
                Text(
                    dt.weekdayNarrow(d.from.plus(i, DateTimeUnit.DAY).dayOfWeek),
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                )
            }
        }
        (0 until 6).forEach { week ->
            Row {
                (0 until 7).forEach { dow ->
                    val day = d.from.plus(week * 7 + dow, DateTimeUnit.DAY)
                    val sum = d.days[day]
                    val inMonth = day.month == d.anchor.month
                    val kind = sum?.kind ?: DayKind.NONE
                    val prnDesc = sum?.prn?.takeIf { it > 0 }?.let { ", " + pluralStringResource(Res.plurals.ed_cal_prn_count, it, it) } ?: ""
                    val desc = (sum?.takeIf { it.total > 0 }?.let { pluralStringResource(Res.plurals.cal_day_desc, it.total, day.day, it.taken, it.total) } ?: day.day.toString()) + prnDesc
                    Column(
                        Modifier.weight(1f).aspectRatio(0.8f).padding(2.dp)
                            .border(
                                if (day == today) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                RoundedCornerShape(8.dp),
                            )
                            .clickable { onDay(day) }
                            .semantics { contentDescription = desc }
                            .padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            day.day.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
                            color = if (inMonth) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                        )
                        if (sum != null && sum.total > 0) {
                            Spacer(Modifier.height(2.dp))
                            DayBadge(kind, s)
                            Text("${sum.taken}/${sum.total}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (sum != null && sum.prn > 0) Text("+${sum.prn}", fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
    }
}

/** Shape + color so the state is readable without color vision. */
@Composable
private fun DayBadge(kind: DayKind, s: StatusColors) {
    val color = dayKindColor(kind, s)
    Box(Modifier.size(18.dp).background(color, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
        when (kind) {
            DayKind.ALL_TAKEN -> Icon(DosisIcons.Filled.Check, null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(14.dp))
            DayKind.PARTIAL -> Icon(DosisIcons.Filled.Remove, null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(14.dp))
            DayKind.NONE_TAKEN -> Text("!", color = MaterialTheme.colorScheme.surface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            else -> {}
        }
    }
}

// ---------------- Year: 12 mini months ----------------

@Composable
private fun YearView(d: CalendarData, weekStart: DayOfWeek, onMonth: (LocalDate) -> Unit) {
    val s = LocalStatusColors.current
    // Display names follow the UI locale; the week start comes from the ViewModel, like WeekView and MonthView.
    val dt = dateTimeText
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        (0 until 4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                (0 until 3).forEach { col ->
                    val first = LocalDate(d.anchor.year, row * 3 + col + 1, 1)
                    Column(Modifier.weight(1f).clickable { onMonth(first) }) {
                        Text(dt.monthShort(first.month).replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelMedium)
                        val lead = leadingBlanks(first, weekStart)
                        val length = first.yearMonth.numberOfDays
                        val cells = lead + length
                        (0 until (cells + 6) / 7).forEach { w ->
                            Row {
                                (0 until 7).forEach { dIdx ->
                                    val idx = w * 7 + dIdx - lead
                                    val day = if (idx in 0 until length) first.plus(idx, DateTimeUnit.DAY) else null
                                    val kind = day?.let { d.days[it]?.kind } ?: DayKind.NONE
                                    Box(
                                        Modifier.weight(1f).aspectRatio(1f).padding(1.dp)
                                            .background(
                                                if (day == null) Color.Transparent
                                                else if (kind == DayKind.NONE) MaterialTheme.colorScheme.surfaceContainerHigh
                                                else dayKindColor(kind, s),
                                                RoundedCornerShape(2.dp),
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Legend() {
    val s = LocalStatusColors.current
    // Wraps instead of scrolling sideways, so no item is cut off at the screen edge.
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(
            DayKind.ALL_TAKEN to Res.string.legend_all_taken,
            DayKind.PARTIAL to Res.string.legend_partial,
            DayKind.NONE_TAKEN to Res.string.legend_none_taken,
            DayKind.PLANNED to Res.string.legend_planned,
        ).forEach { (k, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                DayBadge(k, s)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrnGlyph(Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(Res.string.ed_cal_prn_label), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** As-needed dose glyph: a "+" in a diamond, distinct from every status icon. */
@Composable
private fun PrnGlyph(modifier: Modifier = Modifier) {
    Box(modifier.padding(3.dp).rotate(45f).background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
        Icon(DosisIcons.Filled.Add, null, tint = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.rotate(-45f).size(12.dp))
    }
}

@Composable
private fun PrnCount(n: Int) {
    val desc = pluralStringResource(Res.plurals.ed_cal_prn_count, n, n)
    Text(
        "+$n", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { contentDescription = desc },
    )
}
