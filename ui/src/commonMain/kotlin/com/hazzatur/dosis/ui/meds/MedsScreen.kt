package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.MedDot
import com.hazzatur.dosis.ui.common.PeopleView
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.common.PersonFilterChips
import com.hazzatur.dosis.ui.common.personDisplay
import com.hazzatur.dosis.ui.common.personName
import com.hazzatur.dosis.ui.common.rememberPeopleView
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.common.timeText
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.as_needed
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.course_ends
import com.hazzatur.dosis.ui.res.course_progress
import com.hazzatur.dosis.ui.res.course_stopped
import com.hazzatur.dosis.ui.res.ed_edit
import com.hazzatur.dosis.ui.res.ed_meds_empty
import com.hazzatur.dosis.ui.res.ed_prn_earlier
import com.hazzatur.dosis.ui.res.ed_prn_last_uses
import com.hazzatur.dosis.ui.res.ed_prn_limit_max
import com.hazzatur.dosis.ui.res.ed_prn_limit_min
import com.hazzatur.dosis.ui.res.ed_prn_take_now
import com.hazzatur.dosis.ui.res.ed_resume
import com.hazzatur.dosis.ui.res.ed_resumed_msg
import com.hazzatur.dosis.ui.res.ed_save_failed
import com.hazzatur.dosis.ui.res.ed_section_stopped
import com.hazzatur.dosis.ui.res.ed_seg_care_plan
import com.hazzatur.dosis.ui.res.ed_seg_medicines
import com.hazzatur.dosis.ui.res.ed_title_new
import com.hazzatur.dosis.ui.res.every_n_hours
import com.hazzatur.dosis.ui.res.every_n_min
import com.hazzatur.dosis.ui.res.meds_empty_person
import com.hazzatur.dosis.ui.res.next_dose
import com.hazzatur.dosis.ui.res.stop_course
import com.hazzatur.dosis.ui.res.stop_course_body
import com.hazzatur.dosis.ui.res.stop_course_title
import com.hazzatur.dosis.ui.res.tab_meds
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val NEW = "\u0000new"

/**
 * The effective Meds/Today filter (plan §6): the stored choice, or Everyone when its person / group no longer exists.
 * Opening from a reminder already reset the stored value (MainActivity), so `fromReminder` is false here.
 */
internal fun effectiveFilter(stored: String, view: PeopleView): ViewFilter =
    ViewFilter.effective(stored, fromReminder = false, people = view.visible.mapTo(HashSet()) { it.id }) { id ->
        view.groupsOf(id).toSet()
    }

/** Whether [med] passes [filter] (a view choice only: reminders never read it). */
internal fun ViewFilter.shows(med: MedicationEntity): Boolean = when (this) {
    ViewFilter.Everyone -> true
    is ViewFilter.Person -> med.personId == personId
    is ViewFilter.Group -> med.personId == personId && PersonRules.fold(med.groupName) == PersonRules.fold(group)
}

/** One block of the Meds list: a person (header with 2+ people) and, when that person has groups, one group. */
internal data class MedSection(val personId: String, val group: String, val showPerson: Boolean, val showGroup: Boolean, val meds: List<MedicationEntity>)

/**
 * Meds grouped person → group (plan §6): people in display order (a person unknown here last, as "?"), inside each
 * the ungrouped medicines first, then each group by name. With one person and no groups: one block without headers
 * (the v0.6 list).
 */
internal fun medSections(meds: List<MedicationEntity>, view: PeopleView): List<MedSection> {
    val order = view.live.map { it.id }
    val byPerson = meds.groupBy { it.personId }
    val ids = order.filter { it in byPerson } + byPerson.keys.filter { it !in order }.sorted()
    val showPerson = view.multiple || ids.size > 1
    return ids.flatMap { pid ->
        val list = byPerson.getValue(pid)
        val groups = list.groupBy { it.groupName.trim() }
        val named = groups.keys.filter { it.isNotEmpty() }.sortedBy { PersonRules.fold(it) }
        val hasGroups = named.isNotEmpty()
        val blocks = listOfNotNull(groups[""]?.let { "" to it }) + named.map { it to groups.getValue(it) }
        blocks.mapIndexed { i, (g, ms) -> MedSection(pid, g, showPerson && i == 0, hasGroups && g.isNotEmpty(), ms) }
    }
}

@Composable
fun MedsScreen(contentPadding: PaddingValues, snackbar: SnackbarHostState) {
    var segment by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var prefill by remember { mutableStateOf<EditorValues?>(null) }
    val scope = rememberCoroutineScope()
    val g = LocalServices.current
    val view = rememberPeopleView()
    val stored by remember { g.settings.flow }.collectAsState(initial = null)
    val filter = effectiveFilter(stored?.viewFilter ?: "", view)

    editing?.let { target ->
        key(target, prefill) {
            MedicationEditor(
                medId = target.takeIf { it != NEW },
                prefill = prefill,
                contentPadding = contentPadding,
                onDone = { msg ->
                    editing = null
                    prefill = null
                    if (msg != null) scope.launch { snackbar.showSnackbar(msg) }
                },
                onStartNewCourse = { values ->
                    prefill = values
                    editing = NEW
                },
                newFor = filter,
            )
        }
        return
    }

    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.tab_meds), style = MaterialTheme.typography.headlineSmall)
            val options = listOf(Res.string.ed_seg_medicines, Res.string.ed_seg_care_plan)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, res ->
                    SegmentedButton(
                        selected = segment == i, onClick = { segment = i },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(res), maxLines = 2) }
                }
            }
        }
    }

    if (segment == 1) {
        CarePlanScreen(contentPadding, snackbar, header)
    } else {
        MedicineList(
            contentPadding, snackbar, header, view, filter,
            onFilter = { f -> scope.launch { runCatching { g.settings.setViewFilter(f.encode()) } } },
            onEdit = { editing = it }, onAdd = { prefill = null; editing = NEW },
        )
    }
}

@Composable
private fun MedicineList(
    contentPadding: PaddingValues,
    snackbar: SnackbarHostState,
    header: @Composable () -> Unit,
    view: PeopleView,
    filter: ViewFilter,
    onFilter: (ViewFilter) -> Unit,
    onEdit: (String) -> Unit,
    onAdd: () -> Unit,
) {
    val g = LocalServices.current
    val meds = view.meds
    var stopping by remember { mutableStateOf<MedicationEntity?>(null) }
    var resuming by remember { mutableStateOf<MedicationEntity?>(null) }
    val scope = rememberCoroutineScope()
    val prn = rememberPrnFlow(snackbar)
    val shown = meds.filter { filter.shows(it) }
    val active = shown.filter { it.stoppedAt == null }
    val stopped = shown.filter { it.stoppedAt != null }
    val sections = medSections(active, view)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = contentPadding.calculateTopPadding() + 8.dp,
                // Room for the FAB.
                bottom = contentPadding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { header() }
            if (view.showFilterRow) item(key = "filter") {
                PersonFilterChips(filter, view.visible, view::groupsOf, onFilter)
            }
            if (meds.isEmpty()) item { Text(stringResource(Res.string.ed_meds_empty)) }
            else if (shown.isEmpty()) item {
                Text(stringResource(Res.string.meds_empty_person, personDisplay(view.person(filter.personIdOrNull), view.live)))
            }
            sections.forEach { sec ->
                if (sec.showPerson) item(key = "p:${sec.personId}") { PersonHeader(view.person(sec.personId), view) }
                if (sec.showGroup) item(key = "g:${sec.personId}:${sec.group}") {
                    Text(sec.group, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                }
                items(sec.meds, key = { it.id }) { med ->
                    MedCard(med, prn, onClick = { onEdit(med.id) }, onStop = { stopping = med }, onResume = {})
                }
            }
            if (stopped.isNotEmpty()) {
                item { SectionTitle(stringResource(Res.string.ed_section_stopped)) }
                items(stopped, key = { it.id }) { med ->
                    MedCard(med, prn, onClick = { onEdit(med.id) }, onStop = {}, onResume = { resuming = med }, view = view)
                }
            }
        }
        // Material 3 1.5 hides an extended FAB's text from accessibility and names the button after its icon's
        // content description, so the icon carries the label (TalkBack otherwise reads an unlabelled button).
        val addLabel = stringResource(Res.string.ed_title_new)
        ExtendedFloatingActionButton(
            onClick = onAdd,
            icon = { Icon(DosisIcons.Filled.Add, contentDescription = addLabel) },
            text = { Text(addLabel) },
            modifier = Modifier.align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        )
    }

    stopping?.let { med ->
        AlertDialog(
            onDismissRequest = { stopping = null },
            title = { Text(stringResource(Res.string.stop_course_title, med.name)) },
            text = { Text(stringResource(Res.string.stop_course_body)) },
            confirmButton = {
                TextButton(onClick = {
                    stopping = null
                    scope.launch { runCatching { withContext(NonCancellable) { g.repo.stopMedication(med.id) } } }
                }) { Text(stringResource(Res.string.stop_course)) }
            },
            dismissButton = { TextButton(onClick = { stopping = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
    resuming?.let { med ->
        ResumeDialog(med, onDismiss = { resuming = null }) { ms ->
            resuming = null
            scope.launch {
                val ok = runCatching { withContext(NonCancellable) { g.repo.resumeMedication(med.id, ms) } }.isSuccess
                snackbar.showSnackbar(if (ok) getString(Res.string.ed_resumed_msg, med.name) else getString(Res.string.ed_save_failed))
            }
        }
    }
}

/** A person's heading in the Meds list (2+ people): badge + full name, a TalkBack heading. */
@Composable
private fun PersonHeader(person: PersonEntity?, view: PeopleView) {
    Row(
        Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonBadge(person, view.live, Modifier.clearAndSetSemantics { }, showText = false)
        Spacer(Modifier.width(8.dp))
        Text(if (person == null) personDisplay(null, view.live) else personName(person, view.live), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MedCard(
    med: MedicationEntity,
    prn: PrnFlow,
    onClick: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
    /** Stopped list with 2+ people: the card carries the person's badge (there are no person headers there). */
    view: PeopleView? = null,
) {
    val g = LocalServices.current
    val allDoses by remember(med.id) { g.db.doses().observeForMedication(med.id) }.collectAsState(initial = emptyList())
    val spec = remember(med.scheduleJson) { runCatching { g.repo.specOf(med) }.getOrNull() }
    val prnRule = spec?.rule as? ScheduleRule.AsNeeded
    val doses = allDoses.filterNot(::isPrnDose)
    val now = g.nowMs()
    val total = doses.size
    val logged = doses.count { it.status != DoseStatus.PLANNED }
    val taken = doses.count { it.status == DoseStatus.TAKEN }
    val last = doses.maxOfOrNull { it.plannedAt }
    val next = doses.filter { it.status == DoseStatus.PLANNED && it.plannedAt > now }.minOfOrNull { it.plannedAt }
    val editLabel = stringResource(Res.string.ed_edit)

    DosisCard(
        Modifier.clip(CardDefaults.shape).clickable(onClickLabel = editLabel, onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (view != null && view.multiple) {
                PersonBadge(view.person(med.personId), view.live)
                Spacer(Modifier.width(10.dp))
            }
            MedDot(med.colorArgb)
            Spacer(Modifier.width(10.dp))
            Text(med.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Text(
            listOf(med.strength, amountText(med.doseAmount, med.doseUnit), spec?.let { ruleText(it.rule) } ?: "")
                .filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (med.instructions.isNotBlank()) {
            Text(med.instructions, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (prnRule != null) {
            val limits = listOfNotNull(
                prnRule.minIntervalMinutes?.let { stringResource(Res.string.ed_prn_limit_min, durationText(it * 60_000L)) },
                prnRule.maxPerDay?.let { pluralStringResource(Res.plurals.ed_prn_limit_max, it, it) },
            )
            if (limits.isNotEmpty()) Text(limits.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            val uses = allDoses.filter { it.status == DoseStatus.TAKEN }.sortedByDescending { it.actualAt ?: it.plannedAt }.take(5)
            if (uses.isNotEmpty()) {
                Text(
                    stringResource(Res.string.ed_prn_last_uses) + " " + uses.map { whenText(it.actualAt ?: it.plannedAt) }.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (med.stoppedAt == null) {
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { prn.takeNow(med) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.ed_prn_take_now, med.name))
                    }
                    TextButton(onClick = { prn.takeEarlier(med) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.ed_prn_earlier))
                    }
                }
            }
        } else if (total > 0) {
            Spacer(Modifier.size(8.dp))
            LinearProgressIndicator(progress = { logged.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            Text(
                pluralStringResource(Res.plurals.course_progress, total, taken, total) + (last?.let { " · " + stringResource(Res.string.course_ends, dateLabel(dateOf(it, g.zone))) } ?: ""),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
            )
        }
        when {
            med.stoppedAt != null -> Text(stringResource(Res.string.course_stopped, dateLabel(dateOf(med.stoppedAt!!, g.zone))), style = MaterialTheme.typography.bodySmall)
            next != null -> Text(stringResource(Res.string.next_dose, dateLabel(dateOf(next, g.zone)) + " " + timeText(next)), style = MaterialTheme.typography.bodySmall)
        }
        if (med.stoppedAt == null && next != null && prnRule == null) {
            TextButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.stop_course)) }
        }
        if (med.stoppedAt != null) {
            TextButton(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.ed_resume)) }
        }
    }
}

@Composable
private fun ruleText(rule: ScheduleRule): String = when (rule) {
    is ScheduleRule.Interval -> if (rule.everyMinutes % 60 == 0) stringResource(Res.string.every_n_hours, rule.everyMinutes / 60)
        else stringResource(Res.string.every_n_min, rule.everyMinutes)
    is ScheduleRule.TimesOfDay -> {
        val dt = dateTimeText
        rule.times.sorted().joinToString(", ") { dt.time(it) }
    }
    is ScheduleRule.AsNeeded -> stringResource(Res.string.as_needed)
}
