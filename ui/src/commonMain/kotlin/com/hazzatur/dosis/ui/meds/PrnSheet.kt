package com.hazzatur.dosis.ui.meds

import com.hazzatur.dosis.sync.ClockSkewNote
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.repo.PrnBlock
import com.hazzatur.dosis.shared.repo.PrnCheck
import com.hazzatur.dosis.shared.repo.RecentDose
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.backfill_when_title
import com.hazzatur.dosis.ui.res.backfill_when_title_person
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.ed_prn_log_anyway
import com.hazzatur.dosis.ui.res.ed_prn_logged
import com.hazzatur.dosis.ui.res.ed_prn_max_body
import com.hazzatur.dosis.ui.res.ed_prn_max_title
import com.hazzatur.dosis.ui.res.ed_prn_max_title_person
import com.hazzatur.dosis.ui.res.ed_prn_min_is
import com.hazzatur.dosis.ui.res.ed_prn_next_at
import com.hazzatur.dosis.ui.res.ed_prn_override_max
import com.hazzatur.dosis.ui.res.ed_prn_override_min
import com.hazzatur.dosis.ui.res.ed_prn_recent_title
import com.hazzatur.dosis.ui.res.ed_prn_same_ingredient
import com.hazzatur.dosis.ui.res.ed_prn_soon_body
import com.hazzatur.dosis.ui.res.ed_prn_soon_title
import com.hazzatur.dosis.ui.res.ed_prn_wait
import com.hazzatur.dosis.ui.res.ed_save_failed
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.prn_for
import com.hazzatur.dosis.ui.res.person_numbered_fallback
import com.hazzatur.dosis.ui.res.undo
import com.hazzatur.dosis.ui.res.yesterday
import com.hazzatur.dosis.ui.text.DateTimeText
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.today.PeopleInfo
import com.hazzatur.dosis.ui.today.personTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** "13:05" today, "yesterday 21:00" otherwise ([yesterday] = the word, already translated). */
fun whenText(ms: Long, nowMs: Long, zone: TimeZone, dt: DateTimeText, yesterday: String): String {
    val d = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date
    val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
    val t = dt.time(ms)
    return when (d) {
        today -> t
        today.minus(1, DateTimeUnit.DAY) -> "$yesterday $t"
        else -> dt.dateMedium(d) + " " + t
    }
}

/** [whenText] with this composition's clock, zone, formats and language. */
@Composable
fun whenText(ms: Long): String {
    val services = LocalServices.current
    return whenText(ms, services.clock.now().toEpochMilliseconds(), services.zone, dateTimeText, stringResource(Res.string.yesterday))
}

/** "Took it earlier…" at [hour]:[minute] today; a time later than [nowMs] means last night (24 h earlier). */
internal fun prnEarlierAt(hour: Int, minute: Int, nowMs: Long, zone: TimeZone): Long {
    val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
    var at = LocalDateTime(today, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
    if (at > nowMs) at -= 86_400_000L
    return at
}

internal data class PrnPending(val med: MedicationEntity, val atMs: Long, val check: PrnCheck)

/**
 * Logs as-needed doses: check the guard, explain and let the user decide if it says "wait",
 * then log with an Undo snackbar. Never offered from notifications.
 */
@Stable
class PrnFlow internal constructor(
    private val services: AppServices,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
) {
    internal var pending by mutableStateOf<PrnPending?>(null)
    internal var earlierFor by mutableStateOf<MedicationEntity?>(null)
    internal var busy by mutableStateOf(false)

    /** The composition's language and time format, for the snackbar built after logging (set by [rememberPrnFlow]). */
    internal var environment: ResourceEnvironment? = null
    internal var dateTime: DateTimeText? = null

    /** v0.7: who exists (set by [rememberPrnFlow]); with 2+ people the confirmation names the person ("Uno · …"). */
    internal var people: PeopleInfo = PeopleInfo()

    private fun nowMs(): Long = services.clock.now().toEpochMilliseconds()

    /** Start logging a dose of [med] taken now. */
    fun takeNow(med: MedicationEntity) = request(med, nowMs())

    /** Ask for the time first ("took it earlier"). */
    fun takeEarlier(med: MedicationEntity) { earlierFor = med }

    internal fun request(med: MedicationEntity, atMs: Long) {
        if (busy) return
        busy = true
        scope.launch {
            val check = runCatching { services.repo.asNeededCheck(med.id, atMs) }.getOrElse { PrnCheck(allowed = true) }
            busy = false
            if (check.allowed) log(med, atMs, "") else pending = PrnPending(med, atMs, check)
        }
    }

    internal fun log(med: MedicationEntity, atMs: Long, note: String) {
        scope.launch {
            val repo = services.repo
            val dose = runCatching { withContext(NonCancellable) { repo.takeAsNeeded(med.id, atMs, note) } }.getOrNull()
            try {
                if (dose == null) {
                    snackbar.showSnackbar(text(Res.string.ed_save_failed))
                    return@launch
                }
                val time = dateTime?.time(atMs) ?: ""
                val r = snackbar.showSnackbar(
                    tagPrefix(med) + text(Res.string.ed_prn_logged, med.name, time),
                    actionLabel = text(Res.string.undo), duration = SnackbarDuration.Long,
                )
                if (r == SnackbarResult.ActionPerformed) runCatching { withContext(NonCancellable) { repo.undoAsNeeded(dose.id) } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The dose is logged; only the confirmation could not be shown.
            }
        }
    }

    /** "Uno · " with 2+ people, "" with one (v0.6 text). A label is a tag, never a sentence subject (UX 1.3). */
    private suspend fun tagPrefix(med: MedicationEntity): String {
        val info = people
        if (!info.multiple) return ""
        val person = info.person(med.personId) ?: return PersonLabel.UNKNOWN + " · "
        val fallback = text(Res.string.person_numbered_fallback, PersonLabel.number(person, info.everyone))
        return PersonLabel.display(person, info.everyone) { fallback } + " · "
    }

    private suspend fun text(res: StringResource, vararg args: Any): String =
        environment?.let { getString(it, res, *args) } ?: getString(res, *args)
}

/** Remembers a [PrnFlow] and hosts its dialogs (place it once in the screen). */
@Composable
fun rememberPrnFlow(snackbar: SnackbarHostState): PrnFlow {
    val services = LocalServices.current
    val scope = rememberCoroutineScope()
    val flow = remember(snackbar) { PrnFlow(services, scope, snackbar) }
    val environment = rememberResourceEnvironment()
    val dt = dateTimeText
    val everyone by remember { services.repo.observeEveryone() }.collectAsState(initial = listOf(PersonEntity.DEFAULT))
    val meds by remember { services.db.medications().observeAll() }.collectAsState(initial = emptyList())
    val people = remember(everyone, meds) { PeopleInfo(everyone, meds) }
    SideEffect {
        flow.environment = environment
        flow.dateTime = dt
        flow.people = people
    }

    flow.pending?.let { p -> PrnGuardDialog(p, people, onWait = { flow.pending = null }, onLogAnyway = { note -> flow.pending = null; flow.log(p.med, p.atMs, note) }) }
    flow.earlierFor?.let { med ->
        val now = Instant.fromEpochMilliseconds(services.clock.now().toEpochMilliseconds()).toLocalDateTime(services.zone)
        PrnTimeDialog(
            initial = LocalTime(now.hour, now.minute),
            title = if (people.multiple) stringResource(Res.string.backfill_when_title_person, med.name, personTag(people.person(med.personId), people.everyone))
            else stringResource(Res.string.backfill_when_title, med.name),
            onDismiss = { flow.earlierFor = null },
        ) { t ->
            flow.earlierFor = null
            flow.request(med, prnEarlierAt(t.hour, t.minute, services.clock.now().toEpochMilliseconds(), services.zone))
        }
    }
    return flow
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrnTimeDialog(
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

@Composable
private fun PrnGuardDialog(p: PrnPending, people: PeopleInfo, onWait: () -> Unit, onLogAnyway: (note: String) -> Unit) {
    val c = p.check
    val person = people.person(p.med.personId)
    // 2+ people: whose dose this is comes first (UX 2.3); the checks and the recent list are this person's only (repo).
    val tag = if (people.multiple) personTag(person, people.everyone) else null
    val overrideNote = stringResource(if (c.block == PrnBlock.MAX_PER_DAY) Res.string.ed_prn_override_max else Res.string.ed_prn_override_min)
    AlertDialog(
        onDismissRequest = onWait,
        icon = { Icon(DosisIcons.Filled.Warning, null) },
        title = {
            Text(
                if (c.block == PrnBlock.MAX_PER_DAY) {
                    if (tag != null) stringResource(Res.string.ed_prn_max_title_person, tag) else stringResource(Res.string.ed_prn_max_title)
                } else stringResource(Res.string.ed_prn_soon_title, p.med.name)
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tag != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    PersonBadge(person, people.everyone, showText = false)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.prn_for, tag), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                when (c.block) {
                    PrnBlock.MAX_PER_DAY -> {
                        val max = c.maxPerDay ?: c.takenLast24h
                        Text(stringResource(Res.string.ed_prn_max_body, c.takenLast24h, max, c.takenLast24h + 1))
                    }
                    else -> {
                        val last = c.lastTakenAt
                        val next = c.nextAllowedAt
                        if (last != null) {
                            val min = if (next != null) durationText(next - last) else null
                            Text(
                                stringResource(Res.string.ed_prn_soon_body, durationText(p.atMs - last), whenText(last)) +
                                    (min?.let { " " + stringResource(Res.string.ed_prn_min_is, it) } ?: "")
                            )
                        }
                    }
                }
                c.nextAllowedAt?.let { Text(stringResource(Res.string.ed_prn_next_at, whenText(it)), style = MaterialTheme.typography.titleSmall) }
                RecentList(c.recentAll)
                Text(stringResource(Res.string.ed_prn_same_ingredient), style = MaterialTheme.typography.bodySmall)
                ClockSkewNote()
            }
        },
        confirmButton = { Button(onClick = onWait) { Text(stringResource(Res.string.ed_prn_wait)) } },
        dismissButton = { TextButton(onClick = { onLogAnyway(overrideNote) }) { Text(stringResource(Res.string.ed_prn_log_anyway)) } },
    )
}

/** "Taken in the last 24 h" across all of the PERSON's medicines (v0.7: `asNeededCheck` lists only that person's). */
@Composable
internal fun RecentList(recent: List<RecentDose>) {
    if (recent.isEmpty()) return
    Column {
        Text(stringResource(Res.string.ed_prn_recent_title), style = MaterialTheme.typography.titleSmall)
        recent.sortedByDescending { it.takenAt }.forEach { r ->
            Text(
                whenText(r.takenAt) + " · " + listOf(r.medicationName, r.strength).filter { it.isNotBlank() }.joinToString(" "),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
