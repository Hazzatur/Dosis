package com.hazzatur.dosis.ui.today

import com.hazzatur.dosis.sync.RemindersOffBanner
import com.hazzatur.dosis.sync.RingBanners
import com.hazzatur.dosis.sync.ComputerSyncNotices
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.MedDot
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.common.PersonFilterChips
import com.hazzatur.dosis.ui.common.PersonPicker
import com.hazzatur.dosis.ui.common.announceChanges
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.StatusIcon
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.common.statusVisual
import com.hazzatur.dosis.ui.common.timeText
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.meds.PrnFlow
import com.hazzatur.dosis.ui.meds.durationText
import com.hazzatur.dosis.ui.meds.rememberPrnFlow
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.action_skip
import com.hazzatur.dosis.ui.res.action_take
import com.hazzatur.dosis.ui.res.action_take_all
import com.hazzatur.dosis.ui.res.backfill_all_on_time
import com.hazzatur.dosis.ui.res.backfill_all_on_time_desc
import com.hazzatur.dosis.ui.res.backfill_not_taken
import com.hazzatur.dosis.ui.res.backfill_took_at
import com.hazzatur.dosis.ui.res.backfill_unsure
import com.hazzatur.dosis.ui.res.backfill_when_title
import com.hazzatur.dosis.ui.res.backfill_when_title_person
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.ed_cp_add
import com.hazzatur.dosis.ui.res.ed_cp_add_question
import com.hazzatur.dosis.ui.res.ed_prn_available_at
import com.hazzatur.dosis.ui.res.ed_prn_count_of
import com.hazzatur.dosis.ui.res.ed_prn_earlier
import com.hazzatur.dosis.ui.res.ed_prn_last
import com.hazzatur.dosis.ui.res.ed_prn_none_24h
import com.hazzatur.dosis.ui.res.ed_prn_recent_title
import com.hazzatur.dosis.ui.res.ed_prn_section
import com.hazzatur.dosis.ui.res.ed_prn_take_now
import com.hazzatur.dosis.ui.res.ed_save_failed
import com.hazzatur.dosis.ui.res.empty_body
import com.hazzatur.dosis.ui.res.empty_title
import com.hazzatur.dosis.ui.res.filter_hidden_due
import com.hazzatur.dosis.ui.res.filter_show_everyone
import com.hazzatur.dosis.ui.res.follow_up_chip
import com.hazzatur.dosis.ui.res.import_prescription
import com.hazzatur.dosis.ui.res.in_days
import com.hazzatur.dosis.ui.res.isolation_day_of
import com.hazzatur.dosis.ui.res.isolation_until
import com.hazzatur.dosis.ui.res.not_logged_help
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.prn_take_now_desc
import com.hazzatur.dosis.ui.res.question_done
import com.hazzatur.dosis.ui.res.saved
import com.hazzatur.dosis.ui.res.section_due_now
import com.hazzatur.dosis.ui.res.section_next
import com.hazzatur.dosis.ui.res.section_not_logged
import com.hazzatur.dosis.ui.res.section_questions
import com.hazzatur.dosis.ui.res.section_today
import com.hazzatur.dosis.ui.res.sync_banner_reminders_off
import com.hazzatur.dosis.ui.res.sync_banner_turn_on
import com.hazzatur.dosis.ui.res.taken_at
import com.hazzatur.dosis.ui.res.today
import com.hazzatur.dosis.ui.res.today_banner_muted
import com.hazzatur.dosis.ui.res.today_logged_person
import com.hazzatur.dosis.ui.res.today_not_ringing_here
import com.hazzatur.dosis.ui.res.today_take_all_person
import com.hazzatur.dosis.ui.res.tomorrow
import com.hazzatur.dosis.ui.res.too_close_body
import com.hazzatur.dosis.ui.res.too_close_skip
import com.hazzatur.dosis.ui.res.too_close_take_anyway
import com.hazzatur.dosis.ui.res.too_close_title
import com.hazzatur.dosis.ui.res.too_close_title_person
import com.hazzatur.dosis.ui.res.undo
import com.hazzatur.dosis.ui.res.yesterday
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

@Composable
fun TodayScreen(
    snackbar: SnackbarHostState,
    contentPadding: PaddingValues,
    onImport: () -> Unit,
    vm: TodayViewModel = LocalServices.current.let { services -> viewModel { TodayViewModel(services) } },
) {
    val ui by vm.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var warnFor by remember { mutableStateOf<Pair<DoseItem, Long>?>(null) }
    var backfillTimeFor by remember { mutableStateOf<DoseItem?>(null) }
    val prnFlow = rememberPrnFlow(snackbar)
    val computerNotices = !LocalServices.current.platform.isAndroid

    val undoMsg = stringResource(Res.string.undo)
    val savedMsg = stringResource(Res.string.saved)
    val environment = rememberResourceEnvironment()

    // v0.7: with 2+ people every dose surface names its person (a tag, never a sentence subject: UX 1.3). With one
    // person `tagOf` is null everywhere and Today looks exactly like v0.6.
    val everyone = ui.people.everyone
    val tags = everyone.associate { it.id to personTag(it, everyone) }
    val names = everyone.associate { it.id to personFullName(it, everyone) }
    fun tagOf(personId: String?): String? = if (!ui.multiple) null else personId?.let { tags[it] } ?: PersonLabel.UNKNOWN
    fun nameOf(personId: String?): String? = if (!ui.multiple) null else personId?.let { names[it] } ?: PersonLabel.UNKNOWN

    /** Undo snackbar: "Saved" (one person, as v0.6) or "Logged · Uno", so the caregiver sees whose card was hit. */
    fun withUndo(prev: List<DoseEntity>, tag: String?) {
        if (prev.isEmpty()) return
        scope.launch {
            val msg = tag?.let { runCatching { getString(environment, Res.string.today_logged_person, it) }.getOrNull() } ?: savedMsg
            val r = snackbar.showSnackbar(msg, actionLabel = undoMsg, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.undo(prev)
        }
    }
    fun undoFor(item: DoseItem): (List<DoseEntity>) -> Unit = { withUndo(it, tagOf(item.med.personId)) }
    fun undoFor(slot: Slot): (List<DoseEntity>) -> Unit = { withUndo(it, tagOf(slot.personId)) }

    fun requestTake(item: DoseItem) {
        scope.launch {
            val warn = if (item.state == DoseState.OVERDUE) vm.tooCloseWarning(item) else null
            if (warn != null) warnFor = item to warn else vm.take(item, onDone = undoFor(item))
        }
    }

    val addFailed = stringResource(Res.string.ed_save_failed)
    fun addQuestion(text: String, personId: String) {
        vm.addQuestion(text, personId) { ok -> scope.launch { snackbar.showSnackbar(if (ok) savedMsg else addFailed) } }
    }

    if (!ui.loaded) return

    @Composable
    fun Card(slot: Slot, emphasize: Boolean, takeAll: Boolean) = SlotCard(
        slot, emphasize = emphasize,
        person = ui.people.person(slot.personId), people = everyone, tag = tagOf(slot.personId), name = nameOf(slot.personId),
        rings = ui.rings(slot),
        onTake = ::requestTake, onSkip = { vm.skip(it, undoFor(it)) },
        onTakeAll = if (takeAll) { { vm.takeAll(slot, undoFor(slot)) } } else null,
        onUndo = { vm.undo(listOf(it.dose.copy(status = DoseStatus.PLANNED, actualAt = null))) },
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(ui) }
        item { RemindersOffBanner() }
        item(key = "ring-banners") { RingBanners() }
        if (ui.mutedPeople.isNotEmpty()) item(key = "muted") { MutedBanner(ui.mutedPeople.joinToString(", ") { tags[it.id] ?: PersonLabel.UNKNOWN }) }
        if (computerNotices) item { ComputerSyncNotices() }
        if (ui.people.showFilterRow) item(key = "filter") {
            PersonFilterChips(ui.filter, ui.people.visible, ui.people::groupsOf, onChange = { vm.setFilter(it) })
        }
        if (ui.hiddenDue > 0) item(key = "hidden-due") { HiddenDueBanner(ui.hiddenDue) { vm.setFilter(ViewFilter.Everyone) } }

        if (!ui.hasMedications) {
            item {
                DosisCard {
                    Text(stringResource(Res.string.empty_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.empty_body), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.size(12.dp))
                    Button(onClick = onImport) { Text(stringResource(Res.string.import_prescription)) }
                }
            }
        }

        if (ui.notLogged.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.section_not_logged)) }
            item {
                Text(
                    stringResource(Res.string.not_logged_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ui.notLogged.forEach { slot ->
                item(key = "nl-${slot.key}") {
                    BackfillCard(
                        slot = slot,
                        person = ui.people.person(slot.personId), people = everyone, tag = tagOf(slot.personId),
                        onAllOnTime = { vm.allOnTime(slot, undoFor(slot)) },
                        onTookAt = { backfillTimeFor = it },
                        onNotTaken = { vm.skip(it, undoFor(it)) },
                        onUnsure = { vm.unknown(it, undoFor(it)) },
                    )
                }
            }
        }

        if (ui.dueNow.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.section_due_now)) }
            ui.dueNow.forEach { slot ->
                item(key = "due-${slot.key}") { Card(slot, emphasize = true, takeAll = true) }
            }
        }

        if (ui.todaySlots.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.section_today)) }
            ui.todaySlots.filter { s -> ui.dueNow.none { it.key == s.key } }.forEach { slot ->
                item(key = "t-${slot.key}") { Card(slot, emphasize = false, takeAll = true) }
            }
        }

        if (ui.nextSlots.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.section_next)) }
            ui.nextSlots.forEach { slot ->
                item(key = "next-${slot.key}") { Card(slot, emphasize = false, takeAll = false) }
            }
        }

        if (ui.prn.isNotEmpty()) {
            // Kept in its own, visually distinct section, away from the slots' "Take all".
            item(key = "prn") { AsNeededCard(ui, prnFlow, ::tagOf) }
        }

        if (ui.questions.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.section_questions)) }
            item {
                DosisCard {
                    ui.questions.forEach { q ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
                            Icon(DosisIcons.Filled.QuestionAnswer, null, modifier = Modifier.padding(top = 2.dp).size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            if (ui.multiple) {
                                PersonBadge(ui.people.person(q.personId), everyone, showText = false)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(q.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.answerQuestion(q) }) { Text(stringResource(Res.string.question_done)) }
                        }
                    }
                    QuickAddQuestion(startOpen = true, ui = ui) { text, person -> addQuestion(text, person) }
                }
            }
        } else if (ui.hasMedications) {
            item(key = "add-question") { QuickAddQuestion(startOpen = false, ui = ui) { text, person -> addQuestion(text, person) } }
        }
    }

    warnFor?.let { (item, minutes) ->
        AlertDialog(
            onDismissRequest = { warnFor = null },
            title = {
                val tag = tagOf(item.med.personId)
                Text(if (tag != null) stringResource(Res.string.too_close_title_person, tag) else stringResource(Res.string.too_close_title))
            },
            text = { Text(pluralStringResource(Res.plurals.too_close_body, minutes.toInt(), item.med.name, minutes)) },
            confirmButton = {
                TextButton(onClick = { vm.take(item, onDone = undoFor(item)); warnFor = null }) { Text(stringResource(Res.string.too_close_take_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.skip(item, undoFor(item)); warnFor = null }) { Text(stringResource(Res.string.too_close_skip)) }
            },
        )
    }

    backfillTimeFor?.let { item ->
        BackfillTimeDialog(
            item = item,
            tag = tagOf(item.med.personId),
            onDismiss = { backfillTimeFor = null },
            onConfirm = { ms -> vm.take(item, ms, undoFor(item)); backfillTimeFor = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(ui: TodayUi) {
    val dt = dateTimeText
    Column {
        Text(dt.dateFull(ui.today).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.headlineSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.isolation?.let { iso ->
                val start = iso.startDate?.let { LocalDate.parse(it) }
                val end = LocalDate.parse(iso.endDate!!)
                val label = if (start != null) {
                    val day = start.daysUntil(ui.today) + 1
                    val total = start.daysUntil(end)
                    stringResource(Res.string.isolation_day_of, day.coerceAtMost(total), total)
                } else stringResource(Res.string.isolation_until, dt.dateMedium(end))
                AssistChip(onClick = {}, label = { Text(label) }, leadingIcon = { Icon(DosisIcons.Filled.Home, null, Modifier.size(18.dp)) })
            }
            ui.followUp?.let { a ->
                val date = LocalDate.parse(a.date)
                val days = ui.today.daysUntil(date)
                val whenText = when (days) {
                    0 -> stringResource(Res.string.today)
                    1 -> stringResource(Res.string.tomorrow)
                    else -> pluralStringResource(Res.plurals.in_days, days, days)
                }
                AssistChip(
                    onClick = {},
                    label = { Text(stringResource(Res.string.follow_up_chip, dt.dateMedium(date), whenText)) },
                    leadingIcon = { Icon(DosisIcons.Filled.Event, null, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

/** `today_banner_muted` (UX 1.7): who this device doesn't ring for; their cards stay visible with a bell-off icon. */
@Composable
private fun MutedBanner(labels: String) {
    DosisCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(NotificationsOffIcon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(Res.string.today_banner_muted, labels),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** `filter_hidden_due` + `filter_show_everyone` (UX 2.4): a filter never hides a due dose silently. */
@Composable
private fun HiddenDueBanner(count: Int, onShowEveryone: () -> Unit) {
    DosisCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(DosisIcons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                pluralStringResource(Res.plurals.filter_hidden_due, count, count),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f).announceChanges(),
            )
            TextButton(onClick = onShowEveryone, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.filter_show_everyone)) }
        }
    }
}

/**
 * One (time, person) card. With 2+ people ([tag] non-null) the header shows the person's badge and "Take all · Uno";
 * a person this device doesn't ring for ([rings] false) shows a bell-off icon + "Doesn't ring here" (UX 1.7).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotCard(
    slot: Slot,
    emphasize: Boolean,
    person: PersonEntity?,
    people: List<PersonEntity>,
    tag: String?,
    name: String?,
    rings: Boolean,
    onTake: (DoseItem) -> Unit,
    onSkip: (DoseItem) -> Unit,
    onTakeAll: (() -> Unit)?,
    onUndo: (DoseItem) -> Unit,
) {
    val services = LocalServices.current
    val dt = dateTimeText
    val dayLabel = run {
        val zone = services.zone
        val d = dateOf(slot.plannedAt, zone)
        val today = dateOf(services.clock.now().toEpochMilliseconds(), zone)
        when (d) {
            today -> null
            today.plus(1, DateTimeUnit.DAY) -> stringResource(Res.string.tomorrow)
            today.plus(-1, DateTimeUnit.DAY) -> stringResource(Res.string.yesterday)
            else -> dt.dateMedium(d)
        }
    }
    DosisCard(containerColor = if (emphasize) MaterialTheme.colorScheme.secondaryContainer else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        (dayLabel?.let { "$it · " } ?: "") + timeText(slot.plannedAt),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (tag != null) PersonBadge(person, people, Modifier.align(Alignment.CenterVertically))
                }
                if (!rings) NotRingingHere()
            }
            val actionable = slot.items.count { it.state == DoseState.DUE || it.state == DoseState.OVERDUE }
            if (onTakeAll != null && actionable > 1) {
                Button(onClick = onTakeAll, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (tag != null) stringResource(Res.string.today_take_all_person, tag) else stringResource(Res.string.action_take_all))
                }
            }
        }
        Spacer(Modifier.size(4.dp))
        slot.items.forEach { item ->
            DoseRow(item, personName = name, onTake = { onTake(item) }, onSkip = { onSkip(item) }, onUndo = { onUndo(item) })
        }
    }
}

@Composable
private fun NotRingingHere() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Icon(NotificationsOffIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(Res.string.today_not_ringing_here), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** [personName] (2+ people): TalkBack reads the person first, "Uno, Testamol, 1 tablet · 500 mg" (UX §3). */
@Composable
private fun DoseRow(item: DoseItem, personName: String?, onTake: () -> Unit, onSkip: () -> Unit, onUndo: () -> Unit) {
    val services = LocalServices.current
    val v = statusVisual(item.state)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MedDot(item.med.colorArgb)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).then(if (personName != null) Modifier.semantics(mergeDescendants = true) { contentDescription = personName } else Modifier)) {
                Text(item.med.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    // Logged doses show what was logged (the snapshot), not the medication's current amount.
                    listOf(amountText(DoseLogic.amountOf(item.dose, item.med), DoseLogic.unitOf(item.dose, item.med)), item.med.strength)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusIcon(item.state, Modifier.size(22.dp))
            Spacer(Modifier.width(4.dp))
            val label = when (item.state) {
                DoseState.TAKEN -> item.dose.actualAt?.let { stringResource(Res.string.taken_at, timeText(it)) } ?: v.label
                else -> v.label
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = v.color)
            if (item.state == DoseState.TAKEN || item.state == DoseState.SKIPPED || item.state == DoseState.UNKNOWN) {
                IconButton(onClick = onUndo) { Icon(DosisIcons.AutoMirrored.Filled.Undo, stringResource(Res.string.undo)) }
            }
        }
        if (item.med.instructions.isNotBlank() && item.state != DoseState.TAKEN) {
            Text(
                item.med.instructions, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 22.dp, top = 2.dp),
            )
        }
        if (canActOn(item, services.clock.now().toEpochMilliseconds())) {
            Row(Modifier.padding(start = 22.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onTake, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.action_take)) }
                OutlinedButton(onClick = onSkip, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.action_skip)) }
            }
        }
    }
}

/**
 * Take / Skip are offered only for a dose due now, or one planned within the next hour. Never for a NOT_LOGGED
 * (superseded) dose: those can only be back-filled, so the app can't lead to a double dose.
 */
internal fun canActOn(item: DoseItem, now: Long): Boolean =
    item.state == DoseState.DUE || item.state == DoseState.OVERDUE ||
        (item.state == DoseState.UPCOMING && item.dose.plannedAt - now < 60 * 60_000L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackfillCard(
    slot: Slot,
    person: PersonEntity?,
    people: List<PersonEntity>,
    tag: String?,
    onAllOnTime: () -> Unit,
    onTookAt: (DoseItem) -> Unit,
    onNotTaken: (DoseItem) -> Unit,
    onUnsure: (DoseItem) -> Unit,
) {
    val pending = slot.items.filter { it.state == DoseState.NOT_LOGGED }
    if (pending.isEmpty()) return
    val services = LocalServices.current
    val dt = dateTimeText
    val dayLabel = run {
        val zone = services.zone
        val d = dateOf(slot.plannedAt, zone)
        val today = dateOf(services.clock.now().toEpochMilliseconds(), zone)
        if (d == today) stringResource(Res.string.today)
        else if (d == today.plus(-1, DateTimeUnit.DAY)) stringResource(Res.string.yesterday)
        else dt.dateMedium(d)
    }
    DosisCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // One back-fill card per (time, person), never spanning two people (UX 2.3).
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tag != null) PersonBadge(person, people, Modifier.align(Alignment.CenterVertically))
                Text("$dayLabel · ${timeText(slot.plannedAt)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterVertically))
            }
            val desc = tag?.let { stringResource(Res.string.backfill_all_on_time_desc, it) }
            TextButton(onClick = onAllOnTime, modifier = if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier) {
                Text(stringResource(Res.string.backfill_all_on_time))
            }
        }
        pending.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                MedDot(item.med.colorArgb)
                Spacer(Modifier.width(8.dp))
                Text(item.med.name, style = MaterialTheme.typography.bodyLarge)
            }
            FlowRow(Modifier.padding(start = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onTookAt(item) }) { Text(stringResource(Res.string.backfill_took_at)) }
                TextButton(onClick = { onNotTaken(item) }) { Text(stringResource(Res.string.backfill_not_taken)) }
                TextButton(onClick = { onUnsure(item) }) { Text(stringResource(Res.string.backfill_unsure)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackfillTimeDialog(item: DoseItem, tag: String?, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    val services = LocalServices.current
    val planned = Instant.fromEpochMilliseconds(item.dose.plannedAt).toLocalDateTime(services.zone)
    val is24 = dateTimeText.is24Hour
    val state = rememberTimePickerState(initialHour = planned.hour, initialMinute = planned.minute, is24Hour = is24)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (tag != null) stringResource(Res.string.backfill_when_title_person, item.med.name, tag)
                else stringResource(Res.string.backfill_when_title, item.med.name),
            )
        },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(backfillTakenAt(item.dose.plannedAt, state.hour, state.minute, services.clock.now().toEpochMilliseconds(), services.zone))
            }) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

/**
 * The as-needed card. With 2+ people (UX 1.9) rows are grouped under a person header and each person's "taken in the
 * last 24 h" line lists only that person's doses (the same-ingredient check is per person); with one person: v0.6.
 */
@Composable
private fun AsNeededCard(ui: TodayUi, prn: PrnFlow, tagOf: (String?) -> String?) {
    DosisCard(containerColor = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(DosisIcons.Filled.AddCircleOutline, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(Res.string.ed_prn_section), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.semantics { heading() },
            )
        }
        if (!ui.multiple) {
            ui.prn.forEach { p -> PrnRow(ui, p, prn, tag = null) }
            RecentLine(ui.recent24h)
        } else {
            val byPerson = ui.prn.groupBy { it.med.personId }.entries.sortedBy { ui.people.order(it.key) }
            byPerson.forEach { (personId, items) ->
                PersonBadge(
                    ui.people.person(personId), ui.people.everyone,
                    Modifier.padding(top = 12.dp).semantics { heading() },
                )
                items.forEach { p -> PrnRow(ui, p, prn, tag = tagOf(personId)) }
                RecentLine(ui.recent24h.filter { it.med.personId == personId })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrnRow(ui: TodayUi, p: PrnItem, prn: PrnFlow, tag: String?) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MedDot(p.med.colorArgb)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.med.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOf(amountText(p.med.doseAmount, p.med.doseUnit), p.med.strength).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val status = buildList {
            if (p.lastTakenAt != null) add(
                stringResource(Res.string.ed_prn_last, timeText(p.lastTakenAt), durationText(ui.now - p.lastTakenAt))
            ) else add(stringResource(Res.string.ed_prn_none_24h))
            if (p.maxPerDay != null) add(stringResource(Res.string.ed_prn_count_of, p.takenLast24h, p.maxPerDay))
        }.joinToString(" · ")
        Text(status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 22.dp, top = 2.dp))
        p.nextAllowedAt?.let {
            Text(
                stringResource(Res.string.ed_prn_available_at, timeText(it)),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 22.dp, top = 2.dp),
            )
        }
        FlowRow(Modifier.padding(start = 22.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val desc = tag?.let { stringResource(Res.string.prn_take_now_desc, it, p.med.name) }
            OutlinedButton(
                onClick = { prn.takeNow(p.med) },
                modifier = Modifier.heightIn(min = 48.dp).then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier),
            ) {
                Text(stringResource(Res.string.ed_prn_take_now, p.med.name))
            }
            TextButton(onClick = { prn.takeEarlier(p.med) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.ed_prn_earlier))
            }
        }
    }
}

@Composable
private fun RecentLine(recent: List<RecentTaken>) {
    if (recent.isEmpty()) return
    val dt = dateTimeText
    Text(
        stringResource(Res.string.ed_prn_recent_title) + " " +
            recent.joinToString(" · ") { r -> dt.time(r.at) + " " + listOf(r.med.name, r.med.strength).filter { it.isNotBlank() }.joinToString(" ") },
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp),
    )
}

/**
 * "Add a question for the doctor", inline. Collapsed to a small text button unless [startOpen]; saved the same
 * way as in Care plan (a QUESTION instruction).
 */
@Composable
private fun QuickAddQuestion(startOpen: Boolean, ui: TodayUi, onAdd: (text: String, personId: String) -> Unit) {
    var open by remember { mutableStateOf(startOpen) }
    var text by remember { mutableStateOf("") }
    // 2+ people: whose question it is (the filter's person preselected, else nothing: plan §0.7 single-item rule).
    var personId by remember(ui.filter, ui.multiple) {
        mutableStateOf(
            if (ui.multiple) ui.filter.personIdOrNull.orEmpty()
            else ui.people.visible.singleOrNull()?.id ?: PersonEntity.DEFAULT_ID,
        )
    }
    val ready = text.isNotBlank() && personId.isNotEmpty()
    fun submit() { if (ready) { onAdd(text.trim(), personId); text = "" } }
    if (!open) {
        TextButton(onClick = { open = true }) {
            Icon(DosisIcons.Filled.QuestionAnswer, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.ed_cp_add_question))
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            label = { Text(stringResource(Res.string.ed_cp_add_question)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = ::submit, enabled = ready) { Icon(DosisIcons.Filled.Add, stringResource(Res.string.ed_cp_add)) }
    }
    if (ui.multiple) PersonPicker(personId, ui.people.visible, onSelect = { personId = it }, modifier = Modifier.padding(top = 4.dp))
}
