package com.hazzatur.dosis.ui.vitals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.report.ChoosePerson
import com.hazzatur.dosis.ui.report.PersonChoice
import com.hazzatur.dosis.ui.report.numberedPerson
import com.hazzatur.dosis.ui.report.rememberPeople
import com.hazzatur.dosis.ui.res.report_unassigned_hint
import com.hazzatur.dosis.ui.res.vitals_new_person
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.timeText
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.delete
import com.hazzatur.dosis.ui.res.fever
import com.hazzatur.dosis.ui.res.save
import com.hazzatur.dosis.ui.res.tab_vitals
import com.hazzatur.dosis.ui.res.vitals_after_antipyretic
import com.hazzatur.dosis.ui.res.vitals_after_antipyretic_short
import com.hazzatur.dosis.ui.res.vitals_bp
import com.hazzatur.dosis.ui.res.vitals_diastolic
import com.hazzatur.dosis.ui.res.vitals_history
import com.hazzatur.dosis.ui.res.vitals_new
import com.hazzatur.dosis.ui.res.vitals_pulse
import com.hazzatur.dosis.ui.res.vitals_red_flags
import com.hazzatur.dosis.ui.res.vitals_systolic
import com.hazzatur.dosis.ui.res.vitals_temp_chart
import com.hazzatur.dosis.ui.res.vitals_temperature
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.text.fmt1
import com.hazzatur.dosis.ui.theme.LocalStatusColors
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Instant

object Temp {
    const val FEVER_C = 38.0
    fun cToF(c: Double) = c * 9.0 / 5.0 + 32.0
    fun fToC(f: Double) = (f - 32.0) * 5.0 / 9.0
    /** Accepts "38,4" and "38.4". */
    fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

    fun display(v: VitalEntity, unit: TempUnit): String? {
        val c = v.temperatureC ?: return null
        // Show exactly what was typed when units match, so values never drift (100.4 °F stays 100.4).
        if (v.temperatureEntered != null && v.temperatureUnit == unit.name) return fmt(v.temperatureEntered!!) + unitLabel(unit)
        return fmt(if (unit == TempUnit.C) c else cToF(c)) + unitLabel(unit)
    }

    fun unitLabel(u: TempUnit) = if (u == TempUnit.C) " °C" else " °F"

    // v0.4: ((d * 10).roundToInt() / 10.0).toString(). Same rounding; fmt1 prints the rounded value with a dot on
    // every platform, as the JVM's Double.toString does (Kotlin/Wasm's toString differs: "38" for 38.0).
    private fun fmt(d: Double) = fmt1((d * 10).roundToInt() / 10.0)
}

/** "BP 120/80", "Pulse 72", "SpO₂ 97%", "after fever reducer": the non-temperature parts of a reading, as in v0.4. */
internal fun vitalParts(v: VitalEntity, bp: String, pulse: String, afterAntipyreticShort: String): List<String> = buildList {
    if (v.systolic != null || v.diastolic != null) add("$bp ${v.systolic ?: "?"}/${v.diastolic ?: "?"}")
    v.pulse?.let { add("$pulse $it") }
    v.spo2?.let { add("SpO₂ $it%") }
    if (v.afterAntipyretic) add(afterAntipyreticShort)
}

/**
 * Readings of ONE person at a time (v0.7, DECIDED 4): person chips at the top (no "Everyone"; plus "?" when some
 * readings belong to a person this device doesn't know), shown only with 2+ people, so one person sees v0.6's screen.
 * The first person is the view filter's when it selects one (a single-item write; the card title names the person).
 * "After a fever reducer" stays a choice per reading: nothing from another person's doses sets it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VitalsScreen(contentPadding: PaddingValues, settings: AppSettings) {
    val g = LocalServices.current
    val allVitals by remember(g) { g.db.vitals().observeAll() }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val unit = settings.tempUnit
    val people = rememberPeople()
    val numbered = numberedPerson()
    val everyone = people?.everyone.orEmpty()
    val owners = remember(allVitals) { allVitals.mapTo(HashSet()) { it.personId } }
    val choices = remember(people, owners) { people?.let { PersonChoice.choices(it.visible, it.everyone, owners) }.orEmpty() }
    val unknown = people != null && PersonChoice.hasUnknown(everyone, owners)
    val chips = choices.size > 1 || unknown
    var picked by remember { mutableStateOf<String?>(null) }
    val selected = PersonChoice.initial(choices, picked, ViewFilter.decode(settings.viewFilter).personIdOrNull, unknown)
    LaunchedEffect(selected) { picked = selected }
    val vitals = if (chips) allVitals.filter { PersonChoice.matches(it.personId, selected, everyone) } else allVitals
    val label = selected?.takeIf { chips && it != PersonChoice.UNKNOWN }?.let { PersonChoice.label(it, everyone, numbered) }

    var temp by remember { mutableStateOf("") }
    var sys by remember { mutableStateOf("") }
    var dia by remember { mutableStateOf("") }
    var pulse by remember { mutableStateOf("") }
    var spo2 by remember { mutableStateOf("") }
    var afterAntipyretic by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(Res.string.tab_vitals), style = MaterialTheme.typography.headlineSmall) }
        if (chips) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChoosePerson(selected?.takeIf { it != PersonChoice.UNKNOWN }, choices, { picked = it })
                if (unknown) UnknownChip(selected == PersonChoice.UNKNOWN) { picked = PersonChoice.UNKNOWN }
            }
        }
        if (selected != PersonChoice.UNKNOWN) item {
            DosisCard {
                Text(
                    if (label != null) stringResource(Res.string.vitals_new_person, label) else stringResource(Res.string.vitals_new),
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedTextField(
                    temp, { temp = it }, label = { Text(stringResource(Res.string.vitals_temperature) + Temp.unitLabel(unit)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(sys, { sys = it.filter(Char::isDigit) }, label = { Text(stringResource(Res.string.vitals_systolic)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(dia, { dia = it.filter(Char::isDigit) }, label = { Text(stringResource(Res.string.vitals_diastolic)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pulse, { pulse = it.filter(Char::isDigit) }, label = { Text(stringResource(Res.string.vitals_pulse)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(spo2, { spo2 = it.filter(Char::isDigit) }, label = { Text("SpO₂ %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(afterAntipyretic, { afterAntipyretic = it })
                    Text(stringResource(Res.string.vitals_after_antipyretic), style = MaterialTheme.typography.bodyMedium)
                }
                val t = Temp.parse(temp)
                val tempC = t?.let { if (unit == TempUnit.C) it else Temp.fToC(it) }
                val valid = (tempC == null || tempC in 30.0..45.0) && (t != null || sys.isNotEmpty() || pulse.isNotEmpty() || spo2.isNotEmpty())
                // The reading's person: the chosen one (people not read yet: wait, never guess).
                val person = selected?.takeIf { it != PersonChoice.UNKNOWN }
                Button(enabled = valid && person != null, onClick = {
                    val forPerson = person ?: return@Button
                    scope.launch {
                        g.repo.saveVital(
                            g.repo.newVital(personId = forPerson).copy(
                                temperatureC = tempC, temperatureEntered = t, temperatureUnit = t?.let { unit.name },
                                systolic = sys.toIntOrNull(), diastolic = dia.toIntOrNull(), pulse = pulse.toIntOrNull(),
                                spo2 = spo2.toIntOrNull(), afterAntipyretic = afterAntipyretic,
                            )
                        )
                        temp = ""; sys = ""; dia = ""; pulse = ""; spo2 = ""; afterAntipyretic = false
                    }
                }) { Text(stringResource(Res.string.save)) }
            }
        }
        val temps = vitals.filter { it.temperatureC != null }.sortedBy { it.takenAt }
        if (temps.size >= 2) {
            item { SectionTitle(stringResource(Res.string.vitals_temp_chart) + (label?.let { " · $it" } ?: "")) }
            item { DosisCard { TempChart(temps.takeLast(30), unit) } }
        }
        if (vitals.isNotEmpty()) item { SectionTitle(stringResource(Res.string.vitals_history)) }
        items(vitals, key = { it.id }) { v -> VitalRow(v, unit) { scope.launch { g.repo.deleteVital(v.id) } } }
        item {
            Text(stringResource(Res.string.vitals_red_flags), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "?" chip: readings of a person this device doesn't know (an older device or app version wrote them). */
@Composable
private fun UnknownChip(selected: Boolean, onClick: () -> Unit) {
    val hint = stringResource(Res.string.report_unassigned_hint)
    FilterChip(
        selected, onClick, { Text(PersonLabel.UNKNOWN) },
        modifier = Modifier.semantics { contentDescription = hint },
    )
}

@Composable
private fun VitalRow(v: VitalEntity, unit: TempUnit, onDelete: () -> Unit) {
    val status = LocalStatusColors.current
    val date = Instant.fromEpochMilliseconds(v.takenAt).toLocalDateTime(LocalServices.current.zone).date
    DosisCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dateTimeText.dateMedium(date) + " · " + timeText(v.takenAt),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Temp.display(v, unit)?.let {
                    val fever = (v.temperatureC ?: 0.0) >= Temp.FEVER_C
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(DosisIcons.Filled.Thermostat, null, tint = if (fever) status.fever else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                        Text(it + if (fever) "  · " + stringResource(Res.string.fever) else "", style = MaterialTheme.typography.titleMedium,
                            color = if (fever) status.fever else MaterialTheme.colorScheme.onSurface)
                    }
                }
                val parts = vitalParts(
                    v, stringResource(Res.string.vitals_bp), stringResource(Res.string.vitals_pulse),
                    stringResource(Res.string.vitals_after_antipyretic_short),
                )
                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = onDelete) { Icon(DosisIcons.Filled.Delete, stringResource(Res.string.delete)) }
        }
    }
}

@Composable
private fun TempChart(points: List<VitalEntity>, unit: TempUnit) {
    val line = MaterialTheme.colorScheme.primary
    val feverColor = LocalStatusColors.current.fever
    val grid = MaterialTheme.colorScheme.outlineVariant
    val values = points.map { it.temperatureC!! }
    val minC = minOf(values.min(), 36.0) - 0.3
    val maxC = maxOf(values.max(), 38.5) + 0.3
    val desc = points.joinToString { Temp.display(it, unit) ?: "" }
    Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = desc }) {
        val t0 = points.first().takenAt.toFloat()
        val t1 = points.last().takenAt.toFloat().coerceAtLeast(t0 + 1)
        fun x(t: Long) = (t - t0) / (t1 - t0) * size.width
        fun y(c: Double) = (size.height - ((c - minC) / (maxC - minC)) * size.height).toFloat()
        val feverY = y(Temp.FEVER_C)
        drawLine(feverColor, Offset(0f, feverY), Offset(size.width, feverY), strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
        drawLine(grid, Offset(0f, y(37.0)), Offset(size.width, y(37.0)), strokeWidth = 1f)
        val path = Path()
        points.forEachIndexed { i, p ->
            val px = x(p.takenAt); val py = y(p.temperatureC!!)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, line, style = Stroke(width = 4f))
        points.forEach { p ->
            drawCircle(if (p.temperatureC!! >= Temp.FEVER_C) feverColor else line, radius = 7f, center = Offset(x(p.takenAt), y(p.temperatureC!!)))
        }
    }
}
