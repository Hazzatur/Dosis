package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.PlatformBackHandler
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.editor.DraftWarning
import com.hazzatur.dosis.shared.editor.EditImpact
import com.hazzatur.dosis.shared.editor.MedicationDraft
import com.hazzatur.dosis.shared.editor.editImpact
import com.hazzatur.dosis.shared.editor.preview
import com.hazzatur.dosis.shared.editor.previewEdit
import com.hazzatur.dosis.shared.editor.validate
import com.hazzatur.dosis.shared.editor.warnings
import com.hazzatur.dosis.sync.ZoneConfirmDialog
import com.hazzatur.dosis.sync.rememberZoneConfirm
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.PeopleView
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.common.PersonPicker
import com.hazzatur.dosis.ui.common.personDisplay
import com.hazzatur.dosis.ui.common.personName
import com.hazzatur.dosis.ui.common.rememberPeopleView
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.announceChanges
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.course_stopped
import com.hazzatur.dosis.ui.res.delete
import com.hazzatur.dosis.ui.res.ed_add_time
import com.hazzatur.dosis.ui.res.ed_amount
import com.hazzatur.dosis.ui.res.ed_amount_changed_body
import com.hazzatur.dosis.ui.res.ed_amount_changed_title
import com.hazzatur.dosis.ui.res.ed_apply
import com.hazzatur.dosis.ui.res.ed_backfill
import com.hazzatur.dosis.ui.res.ed_backfill_off
import com.hazzatur.dosis.ui.res.ed_backfill_on
import com.hazzatur.dosis.ui.res.ed_change_anyway
import com.hazzatur.dosis.ui.res.ed_change_schedule_title
import com.hazzatur.dosis.ui.res.ed_close
import com.hazzatur.dosis.ui.res.ed_color
import com.hazzatur.dosis.ui.res.ed_colors
import com.hazzatur.dosis.ui.res.ed_count_label
import com.hazzatur.dosis.ui.res.ed_date
import com.hazzatur.dosis.ui.res.ed_days_label
import com.hazzatur.dosis.ui.res.ed_delete_body
import com.hazzatur.dosis.ui.res.ed_deleted_msg
import com.hazzatur.dosis.ui.res.ed_delete_logged
import com.hazzatur.dosis.ui.res.ed_delete_med
import com.hazzatur.dosis.ui.res.ed_delete_title
import com.hazzatur.dosis.ui.res.ed_discard
import com.hazzatur.dosis.ui.res.ed_discard_title
import com.hazzatur.dosis.ui.res.ed_end_count
import com.hazzatur.dosis.ui.res.ed_end_days
import com.hazzatur.dosis.ui.res.ed_end_ongoing
import com.hazzatur.dosis.ui.res.ed_end_until
import com.hazzatur.dosis.ui.res.ed_every_h
import com.hazzatur.dosis.ui.res.ed_first_dose
import com.hazzatur.dosis.ui.res.ed_first_just_took
import com.hazzatur.dosis.ui.res.ed_first_just_took_help
import com.hazzatur.dosis.ui.res.ed_first_pick
import com.hazzatur.dosis.ui.res.ed_form
import com.hazzatur.dosis.ui.res.ed_forms
import com.hazzatur.dosis.ui.res.ed_group
import com.hazzatur.dosis.ui.res.ed_group_prescription
import com.hazzatur.dosis.ui.res.ed_group_supplements
import com.hazzatur.dosis.ui.res.ed_move_body
import com.hazzatur.dosis.ui.res.ed_move_title
import com.hazzatur.dosis.ui.res.ed_move_to_person
import com.hazzatur.dosis.ui.res.ed_person
import com.hazzatur.dosis.ui.res.ed_hours
import com.hazzatur.dosis.ui.res.ed_how_often
import com.hazzatur.dosis.ui.res.ed_impact_added
import com.hazzatur.dosis.ui.res.ed_impact_from
import com.hazzatur.dosis.ui.res.ed_impact_kept
import com.hazzatur.dosis.ui.res.ed_impact_recalc
import com.hazzatur.dosis.ui.res.ed_impact_replaced
import com.hazzatur.dosis.ui.res.ed_instructions
import com.hazzatur.dosis.ui.res.ed_instructions_hint
import com.hazzatur.dosis.ui.res.ed_keep_editing
import com.hazzatur.dosis.ui.res.ed_last_day
import com.hazzatur.dosis.ui.res.ed_midday
import com.hazzatur.dosis.ui.res.ed_minutes
import com.hazzatur.dosis.ui.res.ed_more
import com.hazzatur.dosis.ui.res.ed_morning
import com.hazzatur.dosis.ui.res.ed_name
import com.hazzatur.dosis.ui.res.ed_new_course
import com.hazzatur.dosis.ui.res.ed_new_course_banner
import com.hazzatur.dosis.ui.res.ed_next_dose
import com.hazzatur.dosis.ui.res.ed_next_dose_date
import com.hazzatur.dosis.ui.res.ed_next_dose_help
import com.hazzatur.dosis.ui.res.ed_next_dose_time
import com.hazzatur.dosis.ui.res.ed_night
import com.hazzatur.dosis.ui.res.ed_ongoing_warning
import com.hazzatur.dosis.ui.res.ed_optional
import com.hazzatur.dosis.ui.res.ed_other
import com.hazzatur.dosis.ui.res.ed_preview_first
import com.hazzatur.dosis.ui.res.ed_preview_incomplete
import com.hazzatur.dosis.ui.res.ed_preview_last
import com.hazzatur.dosis.ui.res.ed_preview_next_times
import com.hazzatur.dosis.ui.res.ed_preview_none
import com.hazzatur.dosis.ui.res.ed_preview_ongoing
import com.hazzatur.dosis.ui.res.ed_preview_prn
import com.hazzatur.dosis.ui.res.ed_preview_total
import com.hazzatur.dosis.ui.res.ed_prn_ingredient_hint
import com.hazzatur.dosis.ui.res.ed_prn_max
import com.hazzatur.dosis.ui.res.ed_prn_min
import com.hazzatur.dosis.ui.res.ed_remove
import com.hazzatur.dosis.ui.res.ed_resume
import com.hazzatur.dosis.ui.res.ed_resumed_msg
import com.hazzatur.dosis.ui.res.ed_rule_interval
import com.hazzatur.dosis.ui.res.ed_rule_prn
import com.hazzatur.dosis.ui.res.ed_rule_times
import com.hazzatur.dosis.ui.res.ed_save_failed
import com.hazzatur.dosis.ui.res.ed_section_how_long
import com.hazzatur.dosis.ui.res.ed_section_preview
import com.hazzatur.dosis.ui.res.ed_section_what
import com.hazzatur.dosis.ui.res.ed_section_when
import com.hazzatur.dosis.ui.res.ed_selected
import com.hazzatur.dosis.ui.res.ed_start_date
import com.hazzatur.dosis.ui.res.ed_stop
import com.hazzatur.dosis.ui.res.ed_stopped_msg
import com.hazzatur.dosis.ui.res.ed_strength
import com.hazzatur.dosis.ui.res.ed_strength_hint
import com.hazzatur.dosis.ui.res.ed_time
import com.hazzatur.dosis.ui.res.ed_times
import com.hazzatur.dosis.ui.res.ed_title_edit
import com.hazzatur.dosis.ui.res.ed_title_edit_person
import com.hazzatur.dosis.ui.res.ed_title_new
import com.hazzatur.dosis.ui.res.ed_title_new_person
import com.hazzatur.dosis.ui.res.ed_unit
import com.hazzatur.dosis.ui.res.ed_units
import com.hazzatur.dosis.ui.res.ed_warn_long_course
import com.hazzatur.dosis.ui.res.ed_warn_many_times
import com.hazzatur.dosis.ui.res.ed_warn_short_interval
import com.hazzatur.dosis.ui.res.ed_warn_start_past
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.save
import com.hazzatur.dosis.ui.res.saved
import com.hazzatur.dosis.ui.res.stop_course_body
import com.hazzatur.dosis.ui.res.stop_course_title
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/**
 * Full-screen (in-tab) editor for a new or existing medication.
 * @param medId null for a new medication.
 * @param prefill values for a new medication (e.g. "start a new course").
 * @param onDone close the editor; [message] is shown in a snackbar by the caller.
 * @param onStartNewCourse the old course was stopped; reopen as a NEW medication with these values.
 * @param newFor the Meds filter: a new medicine defaults to its person (and group); the title names the person.
 */
@Composable
internal fun MedicationEditor(
    medId: String?,
    prefill: EditorValues?,
    contentPadding: PaddingValues,
    onDone: (message: String?) -> Unit,
    onStartNewCourse: (EditorValues) -> Unit,
    newFor: ViewFilter = ViewFilter.Everyone,
) {
    val s = LocalServices.current
    val dt = dateTimeText
    val loaded by produceState<Loaded?>(null, medId, prefill) {
        value = loadEditor(s, medId, prefill, newFor, dt::decimal1)
    }
    val l = loaded
    if (l == null) {
        Box(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        PlatformBackHandler { onDone(null) }
        return
    }
    EditorBody(l, prefill != null && medId == null, contentPadding, onDone, onStartNewCourse)
}

private sealed interface Pending {
    data class Edit(val impact: EditImpact?, val amountChanged: Boolean, val scheduleChanged: Boolean, val nextMs: Long?) : Pending
    data object Discard : Pending
    data object Delete : Pending
    data object Stop : Pending
    data object Resume : Pending
    data object MovePick : Pending
    data class MoveConfirm(val personId: String) : Pending
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun EditorBody(
    l: Loaded,
    newCourseBanner: Boolean,
    contentPadding: PaddingValues,
    onDone: (String?) -> Unit,
    onStartNewCourse: (EditorValues) -> Unit,
) {
    val s = LocalServices.current
    val scope = rememberCoroutineScope()
    val med = l.med
    val isNew = med == null
    val withHistory = !isNew && l.hasHistory
    var v by remember { mutableStateOf(l.initial) }
    // What "unchanged" means: the loaded values, updated after a confirmed "Move to another person".
    var baseline by remember { mutableStateOf(l.initial) }
    val people = rememberPeopleView()
    var showErrors by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var saving by remember { mutableStateOf(false) }
    val zone = remember { s.zone }
    val zoneId = zone.id
    val zoneGate = rememberZoneConfirm(zoneId, med?.id)
    val now = remember { s.nowMs() }
    val today = remember { dateOf(now, zone) }
    val nowI = remember { Instant.fromEpochMilliseconds(now) }

    val draft by remember { derivedStateOf { v.toDraft(med?.id, zoneId, withHistory) } }
    val preview = remember(draft, v.nextDate, v.nextTime) {
        draft?.let { d ->
            runCatching {
                if (med != null && withHistory) {
                    val nextMs = if (v.nextDate != null && v.nextTime != null) msOf(v.nextDate!!, v.nextTime!!, zone) else null
                    d.previewEdit(med, l.history, nextMs?.let { Instant.fromEpochMilliseconds(it) }, nowI, 6)
                } else d.preview(nowI, 6)
            }.getOrNull()
        }
    }
    val warnings = remember(draft) { draft?.let { d -> runCatching { d.warnings(nowI) }.getOrNull() } ?: emptyList() }
    val errors: Map<Field, StringResource> = remember(v, draft) {
        editorErrors(v, draft?.let { d -> runCatching { d.validate() }.getOrNull() }, withHistory, today)
    }
    // Resolved in composition so the sections can read them from plain lambdas.
    val errorTexts: Map<Field, String> = errors.mapValues { stringResource(it.value) }
    fun err(f: Field): String? = if (showErrors) errorTexts[f] else null

    val requesters = remember { Field.entries.associateWith { BringIntoViewRequester() } }
    val nameFocus = remember { FocusRequester() }
    val dirty = v != baseline

    LaunchedEffect(Unit) { if (isNew && l.initial.name.isBlank()) runCatching { nameFocus.requestFocus() } }
    // Close button and system back (Android gesture / predictive back included): never lose typed changes silently.
    val back: () -> Unit = { if (dirty) pending = Pending.Discard else onDone(null) }
    PlatformBackHandler(onBack = back)

    val savedMsg = stringResource(Res.string.saved)
    val failedMsg = stringResource(Res.string.ed_save_failed)
    val units = stringArrayResource(Res.array.ed_units)

    fun write(nextMs: Long?, scheduleChanged: Boolean) {
        val d = draft ?: return
        if (saving) return
        saving = true
        scope.launch {
            val ok = runCatching {
                withContext(NonCancellable) { saveEditor(s, med, d, v, nextMs, scheduleChanged) }
            }.isSuccess
            saving = false
            if (ok) onDone(savedMsg) else onDone(failedMsg)
        }
    }

    fun attemptSave() {
        showErrors = true
        if (errors.isNotEmpty()) {
            val field = errors.keys.first()
            scope.launch { requesters[field]?.bringIntoView() }
            if (field == Field.NAME) runCatching { nameFocus.requestFocus() }
            // Screen readers hear the message through ErrorText's live region (v0.4: View.announceForAccessibility).
            return
        }
        if (zoneGate.intercept { attemptSave() }) return
        val d = draft ?: return
        if (med == null || !l.hasHistory) { write(null, scheduleChanged = med == null || v.scheduleKey() != l.initial.scheduleKey()); return }
        val scheduleChanged = v.scheduleKey() != l.initial.scheduleKey()
        val amountChanged = parseDecimal(v.amount) != med.doseAmount || v.unit.trim() != med.doseUnit
        if (!scheduleChanged && !amountChanged) { write(null, false); return }
        val nextMs = if (v.rule != RuleKind.PRN && v.nextDate != null && v.nextTime != null) msOf(v.nextDate!!, v.nextTime!!, zone) else null
        val impact = if (scheduleChanged) runCatching {
            d.editImpact(med, l.history, nextMs?.let { Instant.fromEpochMilliseconds(it) }, now)
        }.getOrNull() else null
        pending = Pending.Edit(impact, amountChanged || impact?.amountChanged == true, scheduleChanged, nextMs)
    }

    Column(
        Modifier.fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding())
            .consumeWindowInsets(contentPadding)
            .imePadding(),
    ) {
        var menu by remember { mutableStateOf(false) }
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = {
                IconButton(onClick = back) {
                    Icon(DosisIcons.Filled.Close, stringResource(Res.string.ed_close))
                }
            },
            // With 2+ people the title names whose medicine this is (RT H5); with one person it reads as in v0.6.
            title = {
                val t = if (people.multiple) stringResource(
                    if (isNew) Res.string.ed_title_new_person else Res.string.ed_title_edit_person,
                    personDisplay(people.person(v.personId), people.live),
                ) else stringResource(if (isNew) Res.string.ed_title_new else Res.string.ed_title_edit)
                Text(t, maxLines = 1)
            },
            actions = {
                TextButton(onClick = ::attemptSave, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.save)) }
                if (!isNew) {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(DosisIcons.Filled.MoreVert, stringResource(Res.string.ed_more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.ed_delete_med), color = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; pending = Pending.Delete },
                            )
                        }
                    }
                }
            },
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (newCourseBanner) {
                DosisCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(stringResource(Res.string.ed_new_course_banner), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (med?.stoppedAt != null) {
                DosisCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text(stringResource(Res.string.course_stopped, dateLabel(dateOf(med.stoppedAt!!, zone))), style = MaterialTheme.typography.bodyMedium)
                }
            }

            // ---------- 1. What ----------
            Heading(stringResource(Res.string.ed_section_what))
            PersonSection(
                people, v, isNew,
                onPick = { id -> v = v.copy(personId = id, group = if (id == v.personId) v.group else "") },
                onMove = { pending = Pending.MovePick },
            )
            OutlinedTextField(
                value = v.name, onValueChange = { v = v.copy(name = it) },
                label = { Text(stringResource(Res.string.ed_name)) },
                singleLine = true,
                isError = err(Field.NAME) != null,
                supportingText = err(Field.NAME)?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus).bringIntoViewRequester(requesters.getValue(Field.NAME)),
            )
            OutlinedTextField(
                value = v.strength, onValueChange = { v = v.copy(strength = it) },
                label = { Text(stringResource(Res.string.ed_strength)) },
                placeholder = { Text(stringResource(Res.string.ed_strength_hint)) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            FormDropdown(v.form) { f ->
                val oldDefault = defaultUnitIndex(v.form)?.let { units[it] }
                val newDefault = defaultUnitIndex(f)?.let { units[it] }
                val unit = if ((v.unit.isBlank() || v.unit == oldDefault) && newDefault != null) newDefault else v.unit
                v = v.copy(form = f, unit = unit)
            }
            FlowRow(
                Modifier.fillMaxWidth().bringIntoViewRequester(requesters.getValue(Field.AMOUNT)),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = v.amount, onValueChange = { v = v.copy(amount = it) },
                    label = { Text(stringResource(Res.string.ed_amount)) },
                    singleLine = true,
                    isError = err(Field.AMOUNT) != null,
                    supportingText = err(Field.AMOUNT)?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.widthIn(min = 120.dp).weight(1f),
                )
                UnitField(v.unit, Modifier.widthIn(min = 160.dp).weight(1.4f)) { v = v.copy(unit = it) }
            }
            OutlinedTextField(
                value = v.instructions, onValueChange = { v = v.copy(instructions = it) },
                label = { Text(stringResource(Res.string.ed_instructions)) },
                placeholder = { Text(stringResource(Res.string.ed_instructions_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            ColorSwatches(v.color) { v = v.copy(color = it) }
            GroupField(people, v) { v = v.copy(group = it) }

            // ---------- 2. When ----------
            Heading(stringResource(Res.string.ed_section_when))
            Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.RULE))) {
                ChoiceRow(
                    options = listOf(
                        RuleKind.INTERVAL to stringResource(Res.string.ed_rule_interval),
                        RuleKind.TIMES to stringResource(Res.string.ed_rule_times),
                        RuleKind.PRN to stringResource(Res.string.ed_rule_prn),
                    ),
                    selected = v.rule,
                    onSelect = { k -> v = v.copy(rule = k) },
                )
                ErrorText(err(Field.RULE))
            }
            when (v.rule) {
                RuleKind.INTERVAL -> IntervalSection(v, { v = it }, ::err, requesters, withHistory, zone)
                RuleKind.TIMES -> TimesSection(v, { v = it }, ::err, requesters, withHistory)
                RuleKind.PRN -> PrnSection(v, { v = it }, ::err, requesters)
                null -> {}
            }
            if (withHistory && v.rule != null && v.rule != RuleKind.PRN) {
                Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.NEXT)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(Res.string.ed_next_dose), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(Res.string.ed_next_dose_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DateTimePickers(
                        v.nextDate, v.nextTime,
                        stringResource(Res.string.ed_next_dose_date), stringResource(Res.string.ed_next_dose_time),
                        onDate = { v = v.copy(nextDate = it) }, onTime = { v = v.copy(nextTime = it) },
                        isError = err(Field.NEXT) != null,
                    )
                    ErrorText(err(Field.NEXT))
                }
            }

            // ---------- 3. For how long ----------
            if (v.rule != null) {
                Heading(stringResource(Res.string.ed_section_how_long))
                EndSection(v, { v = it }, ::err, requesters, withHistory, today)
            }

            // ---------- 4. Preview ----------
            if (v.rule != null) {
                Heading(stringResource(Res.string.ed_section_preview))
                PreviewCard(v, draft, preview, warnings, isNew, now, zone)
                val startInPast = isNew && v.rule != RuleKind.PRN && v.firstMode != FirstDoseMode.JUST_TOOK &&
                    (v.firstDoseMs(zone)?.let { it < now } == true)
                if (startInPast) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(value = v.backfill, role = Role.Switch, onValueChange = { v = v.copy(backfill = it) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(Res.string.ed_backfill), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(if (v.backfill) Res.string.ed_backfill_on else Res.string.ed_backfill_off),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = v.backfill, onCheckedChange = null)
                    }
                }
            }

            // ---------- course actions ----------
            if (med != null) {
                Spacer(Modifier.size(8.dp))
                if (med.stoppedAt == null) {
                    OutlinedButton(onClick = { pending = Pending.Stop }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.ed_stop))
                    }
                } else {
                    Button(onClick = { pending = Pending.Resume }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.ed_resume))
                    }
                }
            }
            Button(onClick = ::attemptSave, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.save))
            }
            Spacer(Modifier.size(24.dp))
        }
    }

    // ---------- dialogs ----------
    ZoneConfirmDialog(zoneGate)
    when (val p = pending) {
        null -> {}
        Pending.Discard -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.ed_discard_title)) },
            confirmButton = { TextButton(onClick = { pending = null; onDone(null) }) { Text(stringResource(Res.string.ed_discard)) } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.ed_keep_editing)) } },
        )
        Pending.Stop -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.stop_course_title, med!!.name)) },
            text = { Text(stringResource(Res.string.stop_course_body)) },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    scope.launch {
                        runCatching { withContext(NonCancellable) { s.repo.stopMedication(med!!.id) } }
                        onDone(getString(Res.string.ed_stopped_msg, med!!.name))
                    }
                }) { Text(stringResource(Res.string.ed_stop)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.cancel)) } },
        )
        Pending.MovePick -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.ed_move_to_person)) },
            text = {
                PersonPicker(
                    selectedId = "", people = people.visible.filter { it.id != v.personId },
                    onSelect = { pending = Pending.MoveConfirm(it) },
                )
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.cancel)) } },
        )
        is Pending.MoveConfirm -> {
            val target = people.person(p.personId)
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(Res.string.ed_move_title, personName(target, people.live))) },
                text = { Text(stringResource(Res.string.ed_move_body, personDisplay(target, people.live))) },
                confirmButton = {
                    TextButton(onClick = {
                        pending = null
                        scope.launch {
                            val ok = runCatching { withContext(NonCancellable) { s.repo.movePerson(med!!.id, p.personId) } }.getOrDefault(false)
                            if (ok) {
                                // The move is written now (history follows); the form keeps any unsaved edits.
                                v = v.copy(personId = p.personId, group = "")
                                baseline = baseline.copy(personId = p.personId, group = "")
                            } else onDone(failedMsg)
                        }
                    }) { Text(stringResource(Res.string.ok)) }
                },
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.cancel)) } },
            )
        }
        Pending.Resume -> ResumeDialog(med!!, onDismiss = { pending = null }) { ms ->
            pending = null
            scope.launch {
                val ok = runCatching { withContext(NonCancellable) { s.repo.resumeMedication(med.id, ms) } }.isSuccess
                onDone(if (ok) getString(Res.string.ed_resumed_msg, med.name) else failedMsg)
            }
        }
        Pending.Delete -> {
            val logged = l.history.count { it.status != DoseStatus.PLANNED }
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(stringResource(Res.string.ed_delete_title, med!!.name)) },
                text = {
                    Text(
                        (if (logged > 0) pluralStringResource(Res.plurals.ed_delete_logged, logged, logged) + " " else "") +
                            stringResource(Res.string.ed_delete_body)
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pending = null
                            scope.launch {
                                runCatching { withContext(NonCancellable) { s.repo.deleteMedication(med!!.id) } }
                                onDone(getString(Res.string.ed_deleted_msg, med!!.name))
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(Res.string.delete)) }
                },
                dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.cancel)) } },
            )
        }
        is Pending.Edit -> EditConfirmDialog(
            p, med!!, v,
            onDismiss = { pending = null },
            onApply = { pending = null; write(p.nextMs, p.scheduleChanged) },
            onNewCourse = {
                pending = null
                scope.launch {
                    runCatching { withContext(NonCancellable) { s.repo.stopMedication(med.id) } }
                    onStartNewCourse(v.asNewCourse(s.nowMs(), s.zone))
                }
            },
        )
    }
}

@Composable
private fun EditConfirmDialog(
    p: Pending.Edit,
    med: MedicationEntity,
    v: EditorValues,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onNewCourse: () -> Unit,
) {
    val impactText = if (!p.scheduleChanged) null else {
        val from = p.nextMs?.let { dayTimeLabel(it) }
        val i = p.impact
        buildString {
            if (from != null) append(stringResource(Res.string.ed_impact_from, from)).append(' ')
            append(stringResource(Res.string.ed_impact_kept)).append(' ')
            if (i != null && (i.removedFuture > 0 || i.addedFuture > 0)) {
                append(pluralStringResource(Res.plurals.ed_impact_replaced, i.removedFuture, i.removedFuture))
                append(' ')
                append(pluralStringResource(Res.plurals.ed_impact_added, i.addedFuture, i.addedFuture))
            } else append(stringResource(Res.string.ed_impact_recalc))
        }
    }
    if (p.amountChanged) {
        val newAmount = com.hazzatur.dosis.ui.common.amountText(parseDecimal(v.amount) ?: med.doseAmount, v.unit.trim())
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(Res.string.ed_amount_changed_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.ed_amount_changed_body, newAmount))
                    impactText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            // Logged doses keep the amount they were taken with, so changing it is safe; a new course is optional.
            confirmButton = { Button(onClick = onApply) { Text(stringResource(Res.string.ed_change_anyway)) } },
            dismissButton = {
                FlowRow {
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
                    TextButton(onClick = onNewCourse) { Text(stringResource(Res.string.ed_new_course)) }
                }
            },
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(Res.string.ed_change_schedule_title)) },
            text = { Text(impactText ?: stringResource(Res.string.ed_impact_recalc)) },
            confirmButton = { Button(onClick = onApply) { Text(stringResource(Res.string.ed_apply)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

// ---------------- sections ----------------

/**
 * Whose medicine (only with 2+ people, so one person sees the v0.6 editor): a new one picks the person; an existing
 * one shows it and offers "Move to another person…" (confirmed, immediate, history follows).
 */
@Composable
private fun PersonSection(people: PeopleView, v: EditorValues, isNew: Boolean, onPick: (String) -> Unit, onMove: () -> Unit) {
    if (!people.multiple) return
    Text(stringResource(Res.string.ed_person), style = MaterialTheme.typography.titleSmall)
    if (isNew) {
        PersonPicker(selectedId = v.personId ?: "", people = people.visible, onSelect = onPick)
    } else {
        PersonBadge(people.person(v.personId), people.live)
        if (people.visible.any { it.id != v.personId }) {
            OutlinedButton(onClick = onMove, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.ed_move_to_person)) }
        }
    }
}

/**
 * Optional free-text group inside the person, with suggestions in a menu (like the unit field): the person's groups,
 * then "Supplements", "Prescription".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupField(people: PeopleView, v: EditorValues, onChange: (String) -> Unit) {
    val own = v.personId?.let { people.groupsOf(it) }.orEmpty()
    val suggestions = (own + stringResource(Res.string.ed_group_supplements) + stringResource(Res.string.ed_group_prescription))
        .distinctBy { PersonRules.fold(it) }
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = v.group, onValueChange = onChange, singleLine = true,
            label = { Text(stringResource(Res.string.ed_group)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            suggestions.forEach { g -> DropdownMenuItem(text = { Text(g) }, onClick = { onChange(g); expanded = false }) }
        }
    }
}

@Composable
private fun Heading(text: String) {
    SectionTitle(text, Modifier.semantics { heading() })
}

@Composable
internal fun ErrorText(msg: String?) {
    if (msg != null) Text(
        msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp).semantics { error(msg) }.announceChanges(),
    )
}

/** Segmented buttons; a radio list at very large font sizes, where segments would truncate. */
@Composable
internal fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit) {
    val large = LocalDensity.current.fontScale > 1.3f
    if (!large) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (value, label) ->
                SegmentedButton(
                    selected = selected == value, onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(label, maxLines = 2, style = MaterialTheme.typography.labelMedium) }
            }
        }
    } else {
        Column(Modifier.selectableGroup()) {
            options.forEach { (value, label) -> RadioRow(selected == value, label) { onSelect(value) } }
        }
    }
}

@Composable
internal fun RadioRow(selected: Boolean, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormDropdown(form: MedForm, onPick: (MedForm) -> Unit) {
    val labels = stringArrayResource(Res.array.ed_forms)
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = labels.getOrElse(form.ordinal) { form.name }, onValueChange = {}, readOnly = true,
            label = { Text(stringResource(Res.string.ed_form)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MedForm.entries.forEach { f ->
                DropdownMenuItem(text = { Text(labels.getOrElse(f.ordinal) { f.name }) }, onClick = { onPick(f); expanded = false })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnitField(unit: String, modifier: Modifier, onChange: (String) -> Unit) {
    val units = stringArrayResource(Res.array.ed_units)
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = unit, onValueChange = onChange, singleLine = true,
            label = { Text(stringResource(Res.string.ed_unit)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            units.forEach { u -> DropdownMenuItem(text = { Text(u) }, onClick = { onChange(u); expanded = false }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatches(selected: Long?, onPick: (Long) -> Unit) {
    val names = stringArrayResource(Res.array.ed_colors)
    val selectedDesc = stringResource(Res.string.ed_selected)
    Text(stringResource(Res.string.ed_color), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MedSwatches.forEachIndexed { i, argb ->
            val isSel = selected == argb
            val name = names.getOrElse(i) { "" }
            Box(
                Modifier.size(48.dp)
                    .selectable(selected = isSel, role = Role.RadioButton, onClick = { onPick(argb) })
                    .semantics { contentDescription = name; if (isSel) stateDescription = selectedDesc },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(36.dp).background(Color(argb.toInt()), CircleShape)
                        .then(if (isSel) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSel) Icon(DosisIcons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun IntervalSection(
    v: EditorValues, set: (EditorValues) -> Unit, err: (Field) -> String?,
    requesters: Map<Field, BringIntoViewRequester>, withHistory: Boolean, zone: TimeZone,
) {
    val s = LocalServices.current
    Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.INTERVAL)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.ed_how_often), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IntervalChoices.forEach { m ->
                FilterChip(
                    selected = !v.customInterval && v.everyMinutes == m,
                    onClick = { set(v.copy(everyMinutes = m, customInterval = false)) },
                    label = { Text(stringResource(Res.string.ed_every_h, m / 60)) },
                )
            }
            FilterChip(
                selected = v.customInterval, onClick = { set(v.copy(customInterval = true)) },
                label = { Text(stringResource(Res.string.ed_other)) },
            )
        }
        if (v.customInterval) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = v.customHours, onValueChange = { set(v.copy(customHours = it.filter(Char::isDigit).take(3))) },
                    label = { Text(stringResource(Res.string.ed_hours)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.widthIn(min = 100.dp, max = 160.dp),
                )
                OutlinedTextField(
                    value = v.customMinutes, onValueChange = { set(v.copy(customMinutes = it.filter(Char::isDigit).take(2))) },
                    label = { Text(stringResource(Res.string.ed_minutes)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.widthIn(min = 100.dp, max = 160.dp),
                )
            }
        }
        ErrorText(err(Field.INTERVAL))
    }
    if (withHistory) return
    Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.FIRST)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.ed_first_dose), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = v.firstMode == FirstDoseMode.JUST_TOOK,
                onClick = {
                    val n = s.nowMs()
                    set(v.copy(firstMode = FirstDoseMode.JUST_TOOK, firstDate = dateOf(n, zone), firstTime = timeOf(n, zone)))
                },
                label = { Text(stringResource(Res.string.ed_first_just_took)) },
            )
            FilterChip(
                selected = v.firstMode == FirstDoseMode.PICK,
                onClick = {
                    if (v.firstMode != FirstDoseMode.PICK) {
                        val n = nextRoundHour(s.nowMs(), zone)
                        set(v.copy(firstMode = FirstDoseMode.PICK, firstDate = n.date, firstTime = n.time))
                    }
                },
                label = { Text(stringResource(Res.string.ed_first_pick)) },
            )
        }
        when (v.firstMode) {
            FirstDoseMode.JUST_TOOK -> {
                val at = v.firstDoseMs(zone)
                if (at != null) Text(
                    stringResource(Res.string.ed_first_just_took_help, dateTimeText.time(at)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FirstDoseMode.PICK -> DateTimePickers(
                v.firstDate, v.firstTime,
                stringResource(Res.string.ed_date), stringResource(Res.string.ed_time),
                onDate = { set(v.copy(firstDate = it)) }, onTime = { set(v.copy(firstTime = it)) },
                isError = err(Field.FIRST) != null,
            )
            null -> {}
        }
        ErrorText(err(Field.FIRST))
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TimesSection(
    v: EditorValues, set: (EditorValues) -> Unit, err: (Field) -> String?,
    requesters: Map<Field, BringIntoViewRequester>, withHistory: Boolean,
) {
    var adding by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    val removeDesc = stringResource(Res.string.ed_remove)
    Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.TIMES)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.ed_times), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            v.times.sorted().forEach { t ->
                val label = timeLabel(t)
                InputChip(
                    selected = true,
                    onClick = { set(v.copy(times = v.times - t)) },
                    label = { Text(label) },
                    trailingIcon = { Icon(DosisIcons.Filled.Close, null, Modifier.size(18.dp)) },
                    modifier = Modifier.semantics { contentDescription = "$label, $removeDesc" },
                )
            }
            AssistChip(
                onClick = { adding = true },
                label = { Text(stringResource(Res.string.ed_add_time)) },
                leadingIcon = { Icon(DosisIcons.Filled.Add, null, Modifier.size(18.dp)) },
            )
        }
        val suggestions = listOf(
            LocalTime(8, 0) to Res.string.ed_morning,
            LocalTime(14, 0) to Res.string.ed_midday,
            LocalTime(21, 0) to Res.string.ed_night,
        ).filter { it.first !in v.times }
        if (suggestions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { (t, res) ->
                AssistChip(
                    onClick = { set(v.copy(times = (v.times + t).distinct().sorted())) },
                    label = { Text(stringResource(res, timeLabel(t))) },
                    leadingIcon = { Icon(DosisIcons.Filled.Add, null, Modifier.size(18.dp)) },
                )
            }
        }
        ErrorText(err(Field.TIMES))
        if (!withHistory) {
            PickerButton(stringResource(Res.string.ed_start_date), dateLabel(v.startDate), onClick = { pickStart = true })
        }
    }
    if (adding) TimePickDialog(LocalTime(8, 0), stringResource(Res.string.ed_add_time), onDismiss = { adding = false }) { t ->
        adding = false
        set(v.copy(times = (v.times + t).distinct().sorted()))
    }
    if (pickStart) DatePickDialog(v.startDate, onDismiss = { pickStart = false }, onPick = { set(v.copy(startDate = it)); pickStart = false })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrnSection(v: EditorValues, set: (EditorValues) -> Unit, err: (Field) -> String?, requesters: Map<Field, BringIntoViewRequester>) {
    Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.PRN)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = v.prnMinHours, onValueChange = { set(v.copy(prnMinHours = it.take(5))) },
            label = { Text(stringResource(Res.string.ed_prn_min)) },
            supportingText = { Text(stringResource(Res.string.ed_optional)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = err(Field.PRN) != null && v.prnMinHours.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = v.prnMax, onValueChange = { set(v.copy(prnMax = it.filter(Char::isDigit).take(3))) },
            label = { Text(stringResource(Res.string.ed_prn_max)) },
            supportingText = { Text(stringResource(Res.string.ed_optional)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = err(Field.PRN) != null && v.prnMax.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        ErrorText(err(Field.PRN))
        Row(verticalAlignment = Alignment.Top) {
            Icon(DosisIcons.Filled.Warning, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.ed_prn_ingredient_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EndSection(
    v: EditorValues, set: (EditorValues) -> Unit, err: (Field) -> String?,
    requesters: Map<Field, BringIntoViewRequester>, withHistory: Boolean, today: LocalDate,
) {
    var pickUntil by remember { mutableStateOf(false) }
    val prn = v.rule == RuleKind.PRN
    val end = v.effectiveEnd()
    val options = if (prn) listOf(EndKind.UNTIL, EndKind.ONGOING) else EndKind.entries
    Column(Modifier.bringIntoViewRequester(requesters.getValue(Field.END)).selectableGroup()) {
        options.forEach { k ->
            val label = stringResource(
                when (k) {
                    EndKind.DAYS -> Res.string.ed_end_days
                    EndKind.COUNT -> Res.string.ed_end_count
                    EndKind.UNTIL -> Res.string.ed_end_until
                    EndKind.ONGOING -> Res.string.ed_end_ongoing
                }
            )
            RadioRow(end == k, label) { set(v.copy(end = k)) }
            if (end == k) {
                Box(Modifier.padding(start = 48.dp, bottom = 8.dp)) {
                    when (k) {
                        EndKind.DAYS -> OutlinedTextField(
                            value = v.days, onValueChange = { set(v.copy(days = it.filter(Char::isDigit).take(4))) },
                            label = { Text(stringResource(Res.string.ed_days_label)) }, singleLine = true,
                            isError = err(Field.END) != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.widthIn(min = 120.dp, max = 200.dp),
                        )
                        EndKind.COUNT -> OutlinedTextField(
                            value = v.count, onValueChange = { set(v.copy(count = it.filter(Char::isDigit).take(4))) },
                            label = { Text(stringResource(Res.string.ed_count_label)) }, singleLine = true,
                            isError = err(Field.END) != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.widthIn(min = 120.dp, max = 200.dp),
                        )
                        EndKind.UNTIL -> PickerButton(
                            stringResource(Res.string.ed_last_day), v.until?.let { dateLabel(it) }, onClick = { pickUntil = true },
                            isError = err(Field.END) != null,
                        )
                        EndKind.ONGOING -> if (!prn) Text(
                            stringResource(Res.string.ed_ongoing_warning),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        ErrorText(err(Field.END))
    }
    if (pickUntil) DatePickDialog(
        v.until ?: v.startDateForEnd(withHistory, today) ?: today,
        onDismiss = { pickUntil = false },
        onPick = { set(v.copy(until = it)); pickUntil = false },
        minDate = v.startDateForEnd(withHistory, today),
    )
}

@Composable
private fun PreviewCard(
    v: EditorValues,
    draft: MedicationDraft?,
    preview: com.hazzatur.dosis.shared.editor.DosePreview?,
    warnings: List<DraftWarning>,
    isNew: Boolean,
    now: Long,
    zone: TimeZone,
) {
    DosisCard {
        when {
            v.rule == RuleKind.PRN -> Text(stringResource(Res.string.ed_preview_prn), style = MaterialTheme.typography.bodyLarge)
            draft == null || preview == null -> Text(stringResource(Res.string.ed_preview_incomplete), style = MaterialTheme.typography.bodyMedium)
            preview.first.isEmpty() && preview.total == 0 -> Text(stringResource(Res.string.ed_preview_none), style = MaterialTheme.typography.bodyLarge)
            else -> {
                val first = preview.first.firstOrNull()?.toEpochMilliseconds()
                val last = preview.last?.toEpochMilliseconds()
                val headline = if (preview.total != null) {
                    pluralStringResource(Res.plurals.ed_preview_total, preview.total!!, preview.total!!) +
                        (first?.let { " · " + stringResource(Res.string.ed_preview_first, dayTimeLabel(it)) } ?: "") +
                        (last?.let { " · " + stringResource(Res.string.ed_preview_last, dayTimeLabel(it)) } ?: "")
                } else {
                    stringResource(Res.string.ed_preview_ongoing) +
                        (first?.let { " · " + stringResource(Res.string.ed_preview_first, dayTimeLabel(it)) } ?: "")
                }
                Text(headline, style = MaterialTheme.typography.bodyLarge)
                if (preview.first.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.ed_preview_next_times) + " " +
                            preview.first.map { dayTimeLabel(it.toEpochMilliseconds()) }.joinToString(" · ") +
                            if ((preview.total ?: Int.MAX_VALUE) > preview.first.size) " …" else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        val texts = buildList {
            warnings.forEach { w ->
                when (w) {
                    DraftWarning.VERY_SHORT_INTERVAL -> add(stringResource(Res.string.ed_warn_short_interval))
                    DraftWarning.VERY_LONG_COURSE -> add(stringResource(Res.string.ed_warn_long_course))
                    DraftWarning.MANY_TIMES_PER_DAY -> add(stringResource(Res.string.ed_warn_many_times))
                    DraftWarning.START_IN_PAST -> if (isNew && v.firstMode != FirstDoseMode.JUST_TOOK) add(stringResource(Res.string.ed_warn_start_past))
                }
            }
            // Local fallbacks so the warnings show even before the shared checks know about them.
            val every = v.intervalMinutes()
            if (v.rule == RuleKind.INTERVAL && every != null && every < 120 && DraftWarning.VERY_SHORT_INTERVAL !in warnings) {
                add(stringResource(Res.string.ed_warn_short_interval))
            }
            if (isNew && v.rule != RuleKind.PRN && v.firstMode != FirstDoseMode.JUST_TOOK && DraftWarning.START_IN_PAST !in warnings &&
                v.firstDoseMs(zone)?.let { it < now } == true
            ) add(stringResource(Res.string.ed_warn_start_past))
            if (v.rule != RuleKind.PRN && v.effectiveEnd() == EndKind.ONGOING) add(stringResource(Res.string.ed_ongoing_warning))
        }.distinct()
        texts.forEach { t ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                Icon(DosisIcons.Filled.Warning, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text(t, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
