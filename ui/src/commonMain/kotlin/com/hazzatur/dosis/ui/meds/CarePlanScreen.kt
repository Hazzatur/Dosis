package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.report.ChoosePerson
import com.hazzatur.dosis.ui.report.PersonChoice
import com.hazzatur.dosis.ui.report.rememberPeople
import com.hazzatur.dosis.ui.res.report_unassigned_hint
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.PlatformBackHandler
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.delete
import com.hazzatur.dosis.ui.res.ed_close
import com.hazzatur.dosis.ui.res.ed_cp_add
import com.hazzatur.dosis.ui.res.ed_cp_add_appointment
import com.hazzatur.dosis.ui.res.ed_cp_add_instruction
import com.hazzatur.dosis.ui.res.ed_cp_add_question
import com.hazzatur.dosis.ui.res.ed_cp_all_day
import com.hazzatur.dosis.ui.res.ed_cp_answer
import com.hazzatur.dosis.ui.res.ed_cp_appointments
import com.hazzatur.dosis.ui.res.ed_cp_asked
import com.hazzatur.dosis.ui.res.ed_cp_delete_title
import com.hazzatur.dosis.ui.res.ed_cp_edit_appointment
import com.hazzatur.dosis.ui.res.ed_cp_edit_instruction
import com.hazzatur.dosis.ui.res.ed_cp_from
import com.hazzatur.dosis.ui.res.ed_cp_instructions
import com.hazzatur.dosis.ui.res.ed_cp_new_appointment
import com.hazzatur.dosis.ui.res.ed_cp_new_instruction
import com.hazzatur.dosis.ui.res.ed_cp_no_appointments
import com.hazzatur.dosis.ui.res.ed_cp_no_instructions
import com.hazzatur.dosis.ui.res.ed_cp_notes
import com.hazzatur.dosis.ui.res.ed_cp_past_appointments
import com.hazzatur.dosis.ui.res.ed_cp_place
import com.hazzatur.dosis.ui.res.ed_cp_show_doctor
import com.hazzatur.dosis.ui.res.ed_cp_text
import com.hazzatur.dosis.ui.res.ed_cp_title
import com.hazzatur.dosis.ui.res.ed_cp_title_hint
import com.hazzatur.dosis.ui.res.ed_date
import com.hazzatur.dosis.ui.res.ed_discard
import com.hazzatur.dosis.ui.res.ed_discard_title
import com.hazzatur.dosis.ui.res.ed_edit
import com.hazzatur.dosis.ui.res.ed_err_text
import com.hazzatur.dosis.ui.res.ed_err_title
import com.hazzatur.dosis.ui.res.ed_err_until
import com.hazzatur.dosis.ui.res.ed_err_until_before
import com.hazzatur.dosis.ui.res.ed_keep_editing
import com.hazzatur.dosis.ui.res.ed_kind_diet
import com.hazzatur.dosis.ui.res.ed_kind_isolation
import com.hazzatur.dosis.ui.res.ed_kind_other
import com.hazzatur.dosis.ui.res.ed_kind_question
import com.hazzatur.dosis.ui.res.ed_last_day
import com.hazzatur.dosis.ui.res.ed_save_failed
import com.hazzatur.dosis.ui.res.ed_time
import com.hazzatur.dosis.ui.res.save
import com.hazzatur.dosis.ui.res.saved
import com.hazzatur.dosis.ui.res.section_questions
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource

/**
 * Instructions (isolation, diet, questions, other) and appointments. Public: MedsScreen (androidApp until ME) calls it.
 * v0.7: they belong to one person. With 2+ people (or rows of a person this device doesn't know, "?") person chips at
 * the top show one person's care plan; new items go to that person (the view filter's person first) and the editors
 * can move an item to another person. With one person the screen is v0.6's.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CarePlanScreen(contentPadding: PaddingValues, snackbar: SnackbarHostState, header: @Composable () -> Unit) {
    val g = LocalServices.current
    val allInstructions by g.db.instructions().observeAll().collectAsState(initial = emptyList())
    val allAppointments by g.db.appointments().observeAll().collectAsState(initial = emptyList())
    val people = rememberPeople()
    val everyone = people?.everyone.orEmpty()
    val owners = remember(allInstructions, allAppointments) {
        (allInstructions.map { it.personId } + allAppointments.map { it.personId }).toSet()
    }
    val choices = remember(people, owners) { people?.let { PersonChoice.choices(it.visible, it.everyone, owners) }.orEmpty() }
    val unknown = people != null && PersonChoice.hasUnknown(everyone, owners)
    val chips = choices.size > 1 || unknown
    val filterPerson by remember(g) { g.settings.flow }.collectAsState(initial = null)
    var picked by remember { mutableStateOf<String?>(null) }
    val selected = PersonChoice.initial(choices, picked, filterPerson?.viewFilter?.let { ViewFilter.decode(it).personIdOrNull }, unknown)
    LaunchedEffect(selected) { picked = selected }
    val instructions = if (chips) allInstructions.filter { PersonChoice.matches(it.personId, selected, everyone) } else allInstructions
    val appointments = if (chips) allAppointments.filter { PersonChoice.matches(it.personId, selected, everyone) } else allAppointments
    // Whose new items are: the chosen person; nothing is added under "?" or before the people are read.
    val newFor = selected?.takeIf { it != PersonChoice.UNKNOWN }
    var editIns by remember { mutableStateOf<Pair<InstructionEntity, Boolean>?>(null) }
    var editApt by remember { mutableStateOf<Pair<AppointmentEntity, Boolean>?>(null) }
    var doctorView by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val failed = stringResource(Res.string.ed_save_failed)
    val saved = stringResource(Res.string.saved)

    fun run(block: suspend () -> Unit, okMsg: String? = null) {
        scope.launch {
            val ok = runCatching { withContext(NonCancellable) { block() } }.isSuccess
            if (!ok) snackbar.showSnackbar(failed) else if (okMsg != null) snackbar.showSnackbar(okMsg)
        }
    }

    editIns?.let { (ins, isNew) ->
        InstructionEditor(
            ins, isNew, contentPadding, if (chips) choices else emptyList(),
            onClose = { editIns = null },
            onSave = { editIns = null; run({ g.repo.saveInstruction(it) }, saved) },
            onDelete = { editIns = null; run({ g.repo.deleteInstruction(ins.id) }) },
        )
        return
    }
    editApt?.let { (apt, isNew) ->
        AppointmentEditor(
            apt, isNew, contentPadding, if (chips) choices else emptyList(),
            onClose = { editApt = null },
            onSave = { editApt = null; run({ g.repo.saveAppointment(it) }, saved) },
            onDelete = { editApt = null; run({ g.repo.deleteAppointment(apt.id) }) },
        )
        return
    }
    val openQuestions = instructions.filter { it.kind == InstructionKind.QUESTION && !it.done }
    if (doctorView) {
        QuestionsForDoctor(openQuestions, contentPadding) { doctorView = false }
        return
    }

    val today = g.clock.todayIn(g.zone).toString()
    val upcoming = appointments.filter { it.date >= today }
    val past = appointments.filter { it.date < today }
    val questions = instructions.filter { it.kind == InstructionKind.QUESTION }.sortedBy { it.done }
    val others = instructions.filter { it.kind != InstructionKind.QUESTION }

    fun newIns(kind: InstructionKind, text: String = "") = InstructionEntity(
        id = g.repo.newId(), kind = kind, text = text, updatedAt = 0, updatedBy = "",
        personId = newFor ?: PersonEntity.DEFAULT_ID,
    )

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { header() }
        if (chips) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChoosePerson(newFor, choices, { picked = it })
                if (unknown) {
                    val hint = stringResource(Res.string.report_unassigned_hint)
                    FilterChip(
                        selected == PersonChoice.UNKNOWN, { picked = PersonChoice.UNKNOWN }, { Text(PersonLabel.UNKNOWN) },
                        modifier = Modifier.semantics { contentDescription = hint },
                    )
                }
            }
        }

        // ----- appointments -----
        item { SectionHeading(stringResource(Res.string.ed_cp_appointments)) }
        if (upcoming.isEmpty()) item { Muted(stringResource(Res.string.ed_cp_no_appointments)) }
        items(upcoming, key = { "a-" + it.id }) { a -> AppointmentCard(a) { editApt = a to false } }
        if (newFor != null) item {
            OutlinedButton(
                onClick = {
                    editApt = AppointmentEntity(id = g.repo.newId(), title = "", date = today, updatedAt = 0, updatedBy = "", personId = newFor) to true
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Icon(DosisIcons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(Res.string.ed_cp_add_appointment)) }
        }

        // ----- questions -----
        item { SectionHeading(stringResource(Res.string.section_questions)) }
        if (newFor != null) item {
            QuickAddQuestion { text -> run({ g.repo.saveInstruction(newIns(InstructionKind.QUESTION, text)) }) }
        }
        items(questions, key = { "q-" + it.id }) { q ->
            QuestionRow(
                q,
                onToggle = { done -> run({ g.repo.saveInstruction(q.copy(done = done)) }) },
                onClick = { editIns = q to false },
            )
        }
        if (openQuestions.isNotEmpty()) item {
            FilledTonalButton(onClick = { doctorView = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.ed_cp_show_doctor))
            }
        }
        // The full report (doses, as-needed use, vitals, questions) for the appointment.
        item { com.hazzatur.dosis.ui.report.DoctorReportEntry() }

        // ----- other instructions -----
        item { SectionHeading(stringResource(Res.string.ed_cp_instructions)) }
        if (others.isEmpty()) item { Muted(stringResource(Res.string.ed_cp_no_instructions)) }
        items(others, key = { "i-" + it.id }) { ins -> InstructionCard(ins) { editIns = ins to false } }
        if (newFor != null) item {
            OutlinedButton(onClick = { editIns = newIns(InstructionKind.GENERAL) to true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(DosisIcons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(Res.string.ed_cp_add_instruction))
            }
        }

        if (past.isNotEmpty()) {
            item { SectionHeading(stringResource(Res.string.ed_cp_past_appointments)) }
            items(past.reversed(), key = { "p-" + it.id }) { a -> AppointmentCard(a) { editApt = a to false } }
        }
    }
}

@Composable
private fun SectionHeading(text: String) = SectionTitle(text, Modifier.semantics { heading() })

@Composable
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun clickableCard(onClick: () -> Unit, label: String) =
    Modifier.clip(CardDefaults.shape).clickable(onClickLabel = label, onClick = onClick)

@Composable
private fun AppointmentCard(a: AppointmentEntity, onClick: () -> Unit) {
    DosisCard(clickableCard(onClick, stringResource(Res.string.ed_edit))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(DosisIcons.Filled.Event, null)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, style = MaterialTheme.typography.titleMedium)
                val date = runCatching { LocalDate.parse(a.date) }.getOrNull()
                val time = a.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                Text(
                    listOfNotNull(date?.let { dateLabel(it) } ?: a.date, time?.let { timeLabel(it) } ?: stringResource(Res.string.ed_cp_all_day))
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (a.location.isNotBlank()) Text(a.location, style = MaterialTheme.typography.bodySmall)
                if (a.notes.isNotBlank()) Text(a.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun kindIcon(kind: InstructionKind): ImageVector = when (kind) {
    InstructionKind.ISOLATION -> DosisIcons.Filled.Home
    InstructionKind.DIET -> DosisIcons.Filled.Restaurant
    InstructionKind.QUESTION -> DosisIcons.Filled.QuestionAnswer
    InstructionKind.GENERAL -> DosisIcons.Filled.Info
}

@Composable
private fun kindLabel(kind: InstructionKind): String = stringResource(
    when (kind) {
        InstructionKind.ISOLATION -> Res.string.ed_kind_isolation
        InstructionKind.DIET -> Res.string.ed_kind_diet
        InstructionKind.QUESTION -> Res.string.ed_kind_question
        InstructionKind.GENERAL -> Res.string.ed_kind_other
    }
)

@Composable
private fun InstructionCard(ins: InstructionEntity, onClick: () -> Unit) {
    val dtt = dateTimeText
    DosisCard(clickableCard(onClick, stringResource(Res.string.ed_edit))) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(kindIcon(ins.kind), null, Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(kindLabel(ins.kind), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(ins.text, style = MaterialTheme.typography.bodyLarge)
                val range = listOfNotNull(ins.startDate, ins.endDate).mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (range.isNotEmpty()) Text(range.joinToString(" – ") { dtt.dateMedium(it) }, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun QuestionRow(q: InstructionEntity, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    DosisCard(clickableCard(onClick, stringResource(Res.string.ed_edit))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = q.done, onCheckedChange = onToggle)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    q.text, style = MaterialTheme.typography.bodyLarge,
                    color = if (q.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                if (q.answer.isNotBlank()) Text(q.answer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun QuickAddQuestion(onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    fun submit() { if (text.isNotBlank()) { onAdd(text.trim()); text = "" } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            label = { Text(stringResource(Res.string.ed_cp_add_question)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = ::submit, enabled = text.isNotBlank()) { Icon(DosisIcons.Filled.Add, stringResource(Res.string.ed_cp_add)) }
    }
}

/** Large text so the questions can be read out or shown at the appointment. */
@Composable
private fun QuestionsForDoctor(questions: List<InstructionEntity>, contentPadding: PaddingValues, onClose: () -> Unit) {
    PlatformBackHandler(onBack = onClose)
    FormFrame(stringResource(Res.string.ed_cp_show_doctor), contentPadding, onClose = onClose, action = null) {
        questions.forEachIndexed { i, q ->
            Text("${i + 1}. ${q.text}", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}

/** Top bar (close + title + optional action) and a scrolling, IME-aware body. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FormFrame(
    title: String,
    contentPadding: PaddingValues,
    onClose: () -> Unit,
    action: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding())
            .consumeWindowInsets(contentPadding)
            .imePadding(),
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = { IconButton(onClick = onClose) { Icon(DosisIcons.Filled.Close, stringResource(Res.string.ed_close)) } },
            title = { Text(title, maxLines = 1) },
            actions = { action?.invoke() },
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = {
                content()
                Spacer(Modifier.size(24.dp))
            },
        )
    }
}

/** Back/close with a discard confirmation when there are unsaved changes; delete with confirmation. */
@Composable
private fun EditFrame(
    title: String,
    contentPadding: PaddingValues,
    dirty: Boolean,
    canDelete: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val close = { if (dirty) confirmDiscard = true else onClose() }
    PlatformBackHandler(onBack = close)
    FormFrame(
        title, contentPadding, onClose = close,
        action = { TextButton(onClick = onSave, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.save)) } },
    ) {
        content()
        if (canDelete) {
            OutlinedButton(
                onClick = { confirmDelete = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(Res.string.delete)) }
        }
    }
    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text(stringResource(Res.string.ed_discard_title)) },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onClose() }) { Text(stringResource(Res.string.ed_discard)) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(Res.string.ed_keep_editing)) } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(Res.string.ed_cp_delete_title)) },
        confirmButton = {
            TextButton(
                onClick = { confirmDelete = false; onDelete() },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(Res.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun InstructionEditor(
    initial: InstructionEntity,
    isNew: Boolean,
    contentPadding: PaddingValues,
    /** 2+ people: whose item this is (shown, and changeable); empty = one person, no picker. */
    people: List<PersonEntity>,
    onClose: () -> Unit,
    onSave: (InstructionEntity) -> Unit,
    onDelete: () -> Unit,
) {
    val g = LocalServices.current
    val today = g.clock.todayIn(g.zone)
    var ins by remember { mutableStateOf(initial) }
    var showErrors by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf(false) }
    var pickEnd by remember { mutableStateOf(false) }
    val start = ins.startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val end = ins.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val textError = if (showErrors && ins.text.isBlank()) stringResource(Res.string.ed_err_text) else null
    val endError = if (showErrors && ins.kind == InstructionKind.ISOLATION && end == null) stringResource(Res.string.ed_err_until)
        else if (start != null && end != null && end < start) stringResource(Res.string.ed_err_until_before) else null

    EditFrame(
        stringResource(if (isNew) Res.string.ed_cp_new_instruction else Res.string.ed_cp_edit_instruction),
        contentPadding, dirty = ins != initial, canDelete = !isNew,
        onClose = onClose,
        onSave = {
            showErrors = true
            val bad = ins.text.isBlank() || (ins.kind == InstructionKind.ISOLATION && end == null) || (start != null && end != null && end < start)
            if (!bad) {
                val cleaned = if (ins.kind == InstructionKind.ISOLATION) ins else ins.copy(startDate = null, endDate = null)
                onSave(cleaned.copy(text = cleaned.text.trim(), answer = cleaned.answer.trim()))
            }
        },
        onDelete = onDelete,
    ) {
        if (people.isNotEmpty()) ChoosePerson(ins.personId, people, { ins = ins.copy(personId = it) })
        ChoiceRow(
            options = InstructionKind.entries.map { it to kindLabel(it) },
            selected = ins.kind,
            onSelect = { ins = ins.copy(kind = it) },
        )
        OutlinedTextField(
            value = ins.text, onValueChange = { ins = ins.copy(text = it) },
            label = { Text(stringResource(if (ins.kind == InstructionKind.QUESTION) Res.string.ed_kind_question else Res.string.ed_cp_text)) },
            isError = textError != null, supportingText = textError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 3, modifier = Modifier.fillMaxWidth(),
        )
        when (ins.kind) {
            InstructionKind.ISOLATION -> {
                FlowRowPickers {
                    PickerButton(stringResource(Res.string.ed_cp_from), start?.let { dateLabel(it) }, onClick = { pickStart = true })
                    PickerButton(stringResource(Res.string.ed_last_day), end?.let { dateLabel(it) }, onClick = { pickEnd = true }, isError = endError != null)
                }
                ErrorText(endError)
            }
            InstructionKind.QUESTION -> {
                OutlinedTextField(
                    value = ins.answer, onValueChange = { ins = ins.copy(answer = it) },
                    label = { Text(stringResource(Res.string.ed_cp_answer)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    minLines = 2, modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = ins.done, role = Role.Checkbox, onValueChange = { ins = ins.copy(done = it) }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = ins.done, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(Res.string.ed_cp_asked), style = MaterialTheme.typography.bodyLarge)
                }
            }
            else -> {}
        }
    }
    if (pickStart) DatePickDialog(start ?: today, onDismiss = { pickStart = false }, onPick = { ins = ins.copy(startDate = it.toString()); pickStart = false })
    if (pickEnd) DatePickDialog(
        end ?: start ?: today, onDismiss = { pickEnd = false },
        onPick = { ins = ins.copy(endDate = it.toString()); pickEnd = false }, minDate = start,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowPickers(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun AppointmentEditor(
    initial: AppointmentEntity,
    isNew: Boolean,
    contentPadding: PaddingValues,
    /** See [InstructionEditor]. */
    people: List<PersonEntity>,
    onClose: () -> Unit,
    onSave: (AppointmentEntity) -> Unit,
    onDelete: () -> Unit,
) {
    val g = LocalServices.current
    val today = g.clock.todayIn(g.zone)
    var a by remember { mutableStateOf(initial) }
    var showErrors by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val date = runCatching { LocalDate.parse(a.date) }.getOrNull()
    val time = a.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val titleError = if (showErrors && a.title.isBlank()) stringResource(Res.string.ed_err_title) else null

    EditFrame(
        stringResource(if (isNew) Res.string.ed_cp_new_appointment else Res.string.ed_cp_edit_appointment),
        contentPadding, dirty = a != initial, canDelete = !isNew,
        onClose = onClose,
        onSave = {
            showErrors = true
            if (a.title.isNotBlank() && date != null) {
                onSave(a.copy(title = a.title.trim(), location = a.location.trim(), notes = a.notes.trim()))
            }
        },
        onDelete = onDelete,
    ) {
        if (people.isNotEmpty()) ChoosePerson(a.personId, people, { a = a.copy(personId = it) })
        OutlinedTextField(
            value = a.title, onValueChange = { a = a.copy(title = it) },
            label = { Text(stringResource(Res.string.ed_cp_title)) },
            placeholder = { Text(stringResource(Res.string.ed_cp_title_hint)) },
            isError = titleError != null, supportingText = titleError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        PickerButton(stringResource(Res.string.ed_date), date?.let { dateLabel(it) }, onClick = { pickDate = true })
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = a.time == null, role = Role.Switch, onValueChange = { allDay ->
                    a = a.copy(time = if (allDay) null else LocalTime(9, 0).toString())
                }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.ed_cp_all_day), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = a.time == null, onCheckedChange = null)
        }
        if (a.time != null) PickerButton(stringResource(Res.string.ed_time), time?.let { timeLabel(it) }, onClick = { pickTime = true })
        OutlinedTextField(
            value = a.location, onValueChange = { a = a.copy(location = it) },
            label = { Text(stringResource(Res.string.ed_cp_place)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = a.notes, onValueChange = { a = a.copy(notes = it) },
            label = { Text(stringResource(Res.string.ed_cp_notes)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2, modifier = Modifier.fillMaxWidth(),
        )
    }
    if (pickDate) DatePickDialog(date ?: today, onDismiss = { pickDate = false }, onPick = { a = a.copy(date = it.toString()); pickDate = false })
    if (pickTime) TimePickDialog(time ?: LocalTime(9, 0), null, onDismiss = { pickTime = false }) { t ->
        a = a.copy(time = t.toString()); pickTime = false
    }
}
