package com.hazzatur.dosis.ui.report

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.ShareSheet
import com.hazzatur.dosis.platform.rememberPdfOut
import com.hazzatur.dosis.platform.rememberSaveFile
import com.hazzatur.dosis.platform.rememberShareSheet
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.report.DoctorReport
import com.hazzatur.dosis.shared.report.DoctorReportModel
import com.hazzatur.dosis.shared.report.ReportInput
import com.hazzatur.dosis.shared.report.ReportScope
import com.hazzatur.dosis.shared.report.forPerson
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.report_close
import com.hazzatur.dosis.ui.res.report_empty_range
import com.hazzatur.dosis.ui.res.report_failed
import com.hazzatur.dosis.ui.res.report_include_notes
import com.hazzatur.dosis.ui.res.report_include_notes_hint
import com.hazzatur.dosis.ui.res.report_lang_en
import com.hazzatur.dosis.ui.res.report_lang_es
import com.hazzatur.dosis.ui.res.report_language
import com.hazzatur.dosis.ui.res.report_patient_name
import com.hazzatur.dosis.ui.res.report_person
import com.hazzatur.dosis.ui.res.report_person_only
import com.hazzatur.dosis.ui.res.report_unassigned
import com.hazzatur.dosis.ui.res.report_unassigned_hint
import com.hazzatur.dosis.ui.res.report_unassigned_whose
import com.hazzatur.dosis.ui.res.report_preview
import com.hazzatur.dosis.ui.res.report_privacy_hint
import com.hazzatur.dosis.ui.res.report_privacy_hint_computer
import com.hazzatur.dosis.ui.res.report_range
import com.hazzatur.dosis.ui.res.report_range_30
import com.hazzatur.dosis.ui.res.report_range_7
import com.hazzatur.dosis.ui.res.report_range_course
import com.hazzatur.dosis.ui.res.report_range_custom
import com.hazzatur.dosis.ui.res.report_range_since_appt
import com.hazzatur.dosis.ui.res.report_range_value
import com.hazzatur.dosis.ui.res.report_save_csv
import com.hazzatur.dosis.ui.res.report_save_pdf
import com.hazzatur.dosis.ui.res.report_save_text
import com.hazzatur.dosis.ui.res.report_saved
import com.hazzatur.dosis.ui.res.report_share_csv
import com.hazzatur.dosis.ui.res.report_share_pdf
import com.hazzatur.dosis.ui.res.report_share_text
import com.hazzatur.dosis.ui.res.report_title
import com.hazzatur.dosis.ui.res.report_working
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.text.isoMinute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** Overrides the platform's share sheet in the report (tests). */
internal val LocalReportShareSheet = staticCompositionLocalOf<ShareSheet?> { null }

private enum class Preset { COURSE, LAST7, LAST30, SINCE_APPT, CUSTOM }

private sealed interface ReportStatus {
    data object Idle : ReportStatus
    data object Working : ReportStatus
    /** Resolved in composition, so it follows the UI language. */
    data class Message(val text: StringResource, val arg: String? = null, val error: Boolean = false) : ReportStatus
}

/** What a finished action leaves behind: the model, and the file's name + bytes when one was made. */
private class Made(val model: DoctorReportModel, val name: String? = null, val bytes: ByteArray? = null)

/**
 * Full-screen "Share with doctor" dialog: the person (v0.7, DECIDED 4: one person per report, never mixed; with 2+
 * people a required choice with no preselection, hidden with one person), date range, report language, optional
 * patient name (kept only in memory while the dialog is open), notes switch, then PDF / text / CSV. Where the platform has no share sheet
 * (desktop, web) the text and CSV are saved as files instead, and PDF is offered only where [rememberPdfOut] can
 * write one (Android).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportDialog(onDismiss: () -> Unit) {
    val services = LocalServices.current
    val dt = dateTimeText
    // Read outside remember and only used to seed the choice: not a key, so the user's pick is never reset by it.
    val uiLanguage = dt.language
    val region = dt.region
    val scope = rememberCoroutineScope()
    val share = LocalReportShareSheet.current ?: rememberShareSheet()
    val pdfOut = rememberPdfOut()
    val zone = remember { services.zone }
    val today = remember { services.clock.todayIn(zone) }
    fun nowMs() = services.clock.now().toEpochMilliseconds()

    // Every row of every person (the report only ever sees [input], one person's part of it).
    var all by remember { mutableStateOf<ReportInput?>(null) }
    val people = rememberPeople()
    val numbered = numberedPerson()
    var picked by remember { mutableStateOf<String?>(null) }
    var showUnassigned by remember { mutableStateOf(false) }
    var courseStart by remember { mutableStateOf<LocalDate?>(null) }
    var lastAppt by remember { mutableStateOf<LocalDate?>(null) }
    var preset by remember { mutableStateOf(Preset.LAST30) }
    var custom by remember { mutableStateOf(today.minus(DatePeriod(days = 6)) to today) }
    var picking by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf(ReportLanguage.of(uiLanguage)) }
    // Never saved: plain remember (not rememberSaveable), gone when the dialog closes.
    var patient by remember { mutableStateOf("") }
    var includeNotes by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<ReportStatus>(ReportStatus.Idle) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }

    val choices = remember(people, all) { people?.let { p -> PersonChoice.choices(p.visible, p.everyone, all?.let(ReportPeople::owners).orEmpty()) }.orEmpty() }
    val several = choices.size > 1
    val person = PersonChoice.bulk(choices, picked)
    val everyone = people?.everyone.orEmpty()
    val personName = person?.let { PersonChoice.name(it, everyone, numbered) }
    // One person's data only (ReportInput.forPerson checks that nothing else passed).
    val input = remember(all, person) { person?.let { all?.forPerson(it) } }
    val unassigned = remember(all, people) { all?.let { a -> people?.let { ReportScope.unassignedCount(a, it.everyone.mapTo(HashSet()) { e -> e.id }) } } ?: 0 }
    val busy = status == ReportStatus.Working || input == null
    // The header names the person: the typed patient name, else (2+ people) the person's name.
    fun header(): String? = ReportPeople.header(patient, if (several) personName else null)

    LaunchedEffect(Unit) {
        runCatching {
            val b = Backup.from(services.db, nowMs())
            ReportInput(b.medications, b.doses, b.vitals, b.instructions, b.appointments)
        }.onSuccess { i ->
            all = i
        }.onFailure { e ->
            status = ReportStatus.Message(Res.string.report_failed, e::class.simpleName ?: "", error = true)
        }
    }
    // A new person: its own course / appointment dates, and nothing left from the previous person's report.
    var seeded by remember { mutableStateOf(false) }
    LaunchedEffect(input) {
        val i = input ?: return@LaunchedEffect
        courseStart = DoctorReport.courseStart(i, zone, nowMs())?.let { if (it > today) today else it }
        lastAppt = DoctorReport.lastAppointmentBefore(i.appointments, today)
        if (!seeded || preset == Preset.COURSE) preset = if (courseStart != null) Preset.COURSE else Preset.LAST30
        if (preset == Preset.SINCE_APPT && lastAppt == null) preset = Preset.LAST30
        seeded = true
    }
    fun choose(id: String) {
        if (id == person) return
        val before = personName
        picked = id
        preview = null
        status = ReportStatus.Idle
        // Prefill (2+ people) the patient field with the person's NAME, never the label; a typed name is kept.
        if (several && (patient.isBlank() || patient.trim() == before)) patient = PersonChoice.name(id, everyone, numbered)
    }

    fun range(): Pair<LocalDate, LocalDate> = when (preset) {
        Preset.COURSE -> (courseStart ?: today.minus(DatePeriod(days = 29))) to today
        Preset.LAST7 -> today.minus(DatePeriod(days = 6)) to today
        Preset.LAST30 -> today.minus(DatePeriod(days = 29)) to today
        Preset.SINCE_APPT -> (lastAppt ?: today.minus(DatePeriod(days = 29))) to today
        Preset.CUSTOM -> custom
    }

    fun model(): DoctorReportModel {
        val (from, to) = range()
        return DoctorReport.build(input!!, from, to, zone, nowMs(), includeNotes)
    }

    fun stamp() = services.clock.todayIn(zone).toString()

    /** Runs [block] off the main thread with a busy state; errors show the exception class only (never data). */
    fun act(block: suspend () -> Made?, after: (Made) -> Unit = {}) {
        if (input == null) return
        status = ReportStatus.Working
        scope.launch {
            runCatching { withContext(Dispatchers.Default) { block() } }
                .onSuccess { made ->
                    status = ReportStatus.Idle
                    if (made == null) return@onSuccess
                    if (made.model.isEmpty) status = ReportStatus.Message(Res.string.report_empty_range)
                    if (made.name != null && made.name.endsWith(".pdf") && made.bytes != null) {
                        preview = withContext(Dispatchers.Default) { pdfOut.preview(made.name, made.bytes, 900) }
                    }
                    runCatching { after(made) }.onFailure { e ->
                        status = ReportStatus.Message(Res.string.report_failed, e::class.simpleName ?: "", error = true)
                    }
                }
                .onFailure { e ->
                    status = ReportStatus.Message(Res.string.report_failed, e::class.simpleName ?: "", error = true)
                }
        }
    }

    fun makePdf(): Made {
        val m = model()
        val L = ReportLocale(language, zone)
        val doc = buildDocument(m, L, header())
        val bytes = pdfOut.write(doc, L, PageSize.forRegion(region), m.generatedAtMs)
        return Made(m, "dosis-report-${stamp()}.pdf", bytes)
    }

    fun makeText(): Made {
        val m = model()
        val text = buildTextSummary(m, ReportLocale(language, zone), header())
        return Made(m, "dosis-report-${stamp()}.txt", text.encodeToByteArray())
    }

    fun makeCsv(): Made {
        val m = model()
        return Made(m, "dosis-doses-${stamp()}.csv", buildDosesCsv(input!!, m, zone, if (several) personName else null).encodeToByteArray())
    }

    val savePdf = rememberSaveFile("application/pdf") { target ->
        if (target == null) return@rememberSaveFile
        act({
            val made = makePdf()
            target.write(made.bytes!!)
            made
        }) { status = ReportStatus.Message(Res.string.report_saved) }
    }

    Dialog(onDismissRequest = onDismiss, properties = reportDialogProperties()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
                    IconButton(onClick = onDismiss) { Icon(DosisIcons.Filled.Close, stringResource(Res.string.report_close)) }
                    Text(
                        stringResource(Res.string.report_title), style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (several) {
                        Text(stringResource(Res.string.report_person), style = MaterialTheme.typography.titleSmall)
                        ChoosePerson(person, choices, ::choose)
                        Text(
                            stringResource(Res.string.report_person_only), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (unassigned > 0) {
                        Text(
                            pluralStringResource(Res.plurals.report_unassigned, unassigned, unassigned),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        AssistChip(onClick = { showUnassigned = true }, label = { Text(stringResource(Res.string.report_unassigned_whose)) })
                    }
                    Text(stringResource(Res.string.report_range), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = if (several) 8.dp else 0.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (courseStart != null) {
                            FilterChip(preset == Preset.COURSE, { preset = Preset.COURSE }, { Text(stringResource(Res.string.report_range_course)) })
                        }
                        FilterChip(preset == Preset.LAST7, { preset = Preset.LAST7 }, { Text(stringResource(Res.string.report_range_7)) })
                        FilterChip(preset == Preset.LAST30, { preset = Preset.LAST30 }, { Text(stringResource(Res.string.report_range_30)) })
                        if (lastAppt != null) {
                            FilterChip(preset == Preset.SINCE_APPT, { preset = Preset.SINCE_APPT }, { Text(stringResource(Res.string.report_range_since_appt)) })
                        }
                        FilterChip(preset == Preset.CUSTOM, { picking = true }, { Text(stringResource(Res.string.report_range_custom)) })
                    }
                    val (from, to) = range()
                    Text(stringResource(Res.string.report_range_value, dt.dateMedium(from), dt.dateMedium(to)), style = MaterialTheme.typography.bodyLarge)

                    Text(stringResource(Res.string.report_language), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(language == ReportLanguage.ES, { language = ReportLanguage.ES }, { Text(stringResource(Res.string.report_lang_es)) })
                        FilterChip(language == ReportLanguage.EN, { language = ReportLanguage.EN }, { Text(stringResource(Res.string.report_lang_en)) })
                    }

                    OutlinedTextField(
                        value = patient, onValueChange = { patient = it.take(80) },
                        label = { Text(stringResource(Res.string.report_patient_name)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(value = includeNotes, role = Role.Switch, onValueChange = { includeNotes = it })
                            .padding(top = 4.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(Res.string.report_include_notes), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(Res.string.report_include_notes_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = includeNotes, onCheckedChange = null)
                    }

                    Text(
                        stringResource(if (share.canShare) Res.string.report_privacy_hint else Res.string.report_privacy_hint_computer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                    )

                    val shareTitle = stringResource(Res.string.report_title)
                    val buttonModifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    if (pdfOut.available && share.canShare) {
                        Button(
                            onClick = { act({ makePdf() }) { m -> share.shareFile(m.name!!, "application/pdf", m.bytes!!, shareTitle) } },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_share_pdf)) }
                    }
                    if (pdfOut.available) {
                        OutlinedButton(
                            onClick = { savePdf.launch("dosis-report-${stamp()}.pdf") },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_save_pdf)) }
                    }
                    if (share.canShare) {
                        OutlinedButton(
                            onClick = {
                                var text = ""
                                act({
                                    val m = model()
                                    text = buildTextSummary(m, ReportLocale(language, zone), header())
                                    Made(m)
                                }) { share.shareText(text, shareTitle) }
                            },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_share_text)) }
                        OutlinedButton(
                            onClick = { act({ makeCsv() }) { m -> share.shareFile(m.name!!, "text/csv", m.bytes!!, shareTitle) } },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_share_csv)) }
                    } else {
                        // Desktop / web: the platform's "share" saves the file (save dialog / download).
                        Button(
                            onClick = { act({ makeText() }) { m -> share.shareFile(m.name!!, "text/plain", m.bytes!!, shareTitle) } },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_save_text)) }
                        OutlinedButton(
                            onClick = { act({ makeCsv() }) { m -> share.shareFile(m.name!!, "text/csv", m.bytes!!, shareTitle) } },
                            enabled = !busy, modifier = buttonModifier,
                        ) { Text(stringResource(Res.string.report_save_csv)) }
                    }

                    when (val st = status) {
                        ReportStatus.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(Res.string.report_working), style = MaterialTheme.typography.bodySmall)
                        }
                        is ReportStatus.Message -> Text(
                            if (st.arg != null) stringResource(st.text, st.arg) else stringResource(st.text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (st.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        ReportStatus.Idle -> {}
                    }

                    preview?.let { bmp ->
                        Text(stringResource(Res.string.report_preview), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        Image(
                            bmp, contentDescription = stringResource(Res.string.report_preview),
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline),
                        )
                    }
                }
            }
        }
        if (showUnassigned) {
            val lines = all?.let { a -> ReportPeople.unassignedLines(a, everyone.mapTo(HashSet()) { it.id }) { ms -> dt.dateTimeMedium(ms) } }.orEmpty()
            AlertDialog(
                onDismissRequest = { showUnassigned = false },
                title = { Text(stringResource(Res.string.report_unassigned_whose)) },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        Text(stringResource(Res.string.report_unassigned_hint), style = MaterialTheme.typography.bodyMedium)
                        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                    }
                },
                confirmButton = { TextButton(onClick = { showUnassigned = false }) { Text(stringResource(Res.string.ok)) } },
            )
        }
        if (picking) {
            RangePickerDialog(
                initial = custom, today = today,
                onDismiss = { picking = false },
                onPicked = { custom = it; preset = Preset.CUSTOM; picking = false },
            )
        }
    }
}

/**
 * Doses in the report's range (nothing in the future) as CSV with a UTF-8 BOM ("yyyy-MM-dd'T'HH:mm" local times).
 * [input] is one person's ([ReportInput.forPerson]); [person] = that person's NAME for the last `person` column (2+
 * people, RT H4), null = the v0.6 columns.
 */
internal fun buildDosesCsv(input: ReportInput, m: DoctorReportModel, zone: TimeZone, person: String? = null): String {
    val now = m.generatedAtMs
    val doses = input.doses.filter { !it.deleted && it.plannedAt >= m.fromMs && it.plannedAt < m.endMs && it.plannedAt <= now }
    return CsvExport.doses(doses, input.medications.associateBy { it.id }, { ms -> isoMinute(ms, zone) }, now, bom = true, person = person)
}

/** M3 date range picker. Its millis are UTC midnights, so they are converted with UTC (not the device's zone). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(
    initial: Pair<LocalDate, LocalDate>,
    today: LocalDate,
    onDismiss: () -> Unit,
    onPicked: (Pair<LocalDate, LocalDate>) -> Unit,
) {
    fun toUtc(d: LocalDate) = d.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    fun fromUtc(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date
    val lastSelectable = toUtc(today)
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = toUtc(initial.first),
        initialSelectedEndDateMillis = toUtc(initial.second),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= lastSelectable
            override fun isSelectableYear(year: Int) = year <= today.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val s = state.selectedStartDateMillis ?: return@TextButton
                    val e = state.selectedEndDateMillis ?: s
                    onPicked(fromUtc(s) to fromUtc(e))
                },
                enabled = state.selectedStartDateMillis != null,
            ) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    ) {
        DateRangePicker(state = state, modifier = Modifier.weight(1f))
    }
}
