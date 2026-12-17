package com.hazzatur.dosis.reminders

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.common.MedDot
import com.hazzatur.dosis.ui.common.formatTime
import com.hazzatur.dosis.ui.lock.LockPolicy
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun isKeyguardLocked(context: Context): Boolean =
    runCatching { context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true }.getOrDefault(false)

/**
 * Full-screen alarm, shown over the lock screen while [AlarmService] rings. Taking or snoozing here does
 * exactly what the notification buttons do, for every slot that is ringing.
 *
 * v0.7 (plan §5.2): the doses that ring here, across every ringing slot, grouped by person. One person: the v0.6 page
 * plus a badge/label heading. Two or more: one section per person, each with its own Take (one tap never logs two
 * people's doses, DECIDED 5).
 */
class AlarmActivity : ComponentActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        val g = graph
        setContent {
            val settings by g.settings.flow.collectAsState(initial = null)
            val ringing by AlarmService.ringing.collectAsState()
            // v0.7: after one person's section is logged the sound stops (the service ends, ringing = null), but the
            // page stays for the other people's sections: it holds on to the slots until they are logged or snoozed.
            var held by remember { mutableStateOf<LongArray?>(null) }
            LaunchedEffect(ringing, held) {
                // Nothing ringing (handled elsewhere, timed out, or opened late) and nothing held: nothing to show.
                if (ringing == null && held == null) finish()
            }
            val slots = ringing ?: held
            val s = settings ?: return@setContent
            DosisTheme(s) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AlarmScreen(
                        slots ?: LongArray(0), s.snoozeMinutes, isTest = slots?.isEmpty() == true,
                        namesOnLockScreen = s.lockScreenShowsNames, appLockEnabled = s.appLockEnabled,
                        keepOpen = { keep, current -> held = if (keep) current else null },
                        done = { finish() },
                    )
                }
            }
        }
    }
}

// ====================================================================== pure parts (unit-tested, no Android calls)

/** One person's part of every ringing slot: the medicines it shows and the dose ids its Take logs. */
internal data class AlarmSection(
    val key: String,
    val person: PersonEntity?,
    val meds: List<MedicationEntity>,
    val ids: List<String>,
    val slots: List<Long>,
)

internal object AlarmSections {
    /**
     * The doses ringing here ([pendingBySlot] = `alertPendingInSlot` of each ringing slot) grouped by person across
     * all slots (AP 0.4: 08:00 Uno + a snoozed 07:50 Dos are two sections), in display order.
     */
    fun build(pendingBySlot: Map<Long, List<DoseEntity>>, meds: Map<String, MedicationEntity>, people: List<PersonEntity>): List<AlarmSection> =
        PersonSlots.group(pendingBySlot.values.flatten(), meds, people).map { g ->
            AlarmSection(
                key = g.key,
                person = g.person,
                meds = g.doses.mapNotNull { meds[it.medicationId] }.distinctBy { it.id },
                ids = g.doses.map { it.id }.distinct(),
                slots = g.doses.map { it.plannedAt }.distinct().sorted(),
            )
        }
}

/** What the alarm page's buttons do (plan §5.2). Pure over [SlotActionOps], so it is unit-tested. */
internal object AlarmActions {

    /**
     * Take one person's section: exactly its ids. Logged → silence (someone is there) and refresh each of its slots
     * (the other people's notifications stay: never cancel every slot, RT C4). Refused → nothing written, keeps ringing.
     * @return true when logged.
     */
    suspend fun take(section: AlarmSection, ops: SlotActionOps): Boolean {
        ops.takeShown(section.ids) ?: return false
        ops.silence()
        for (slot in section.slots) ops.refreshSlot(slot)
        ops.reconcile()
        return true
    }

    /**
     * Take while the lines couldn't be read: the guarded legacy take of each ringing slot (it refuses a slot holding
     * two people's doses). Silences only when every slot was logged.
     */
    suspend fun takeSlots(slots: List<Long>, ops: SlotActionOps): Boolean {
        var all = true
        for (slot in slots) {
            if (ops.takeAllInSlotOrNull(slot) == null) all = false else ops.refreshSlot(slot)
        }
        if (all) ops.silence()
        ops.reconcile()
        return all
    }

    /** Snooze [sections] (the people not logged yet; none = every ringing slot as a whole, as in v0.6). Their notifications go. */
    suspend fun snooze(sections: List<AlarmSection>, slots: List<Long>, minutes: Int, ops: SlotActionOps) {
        ops.silence()
        if (sections.isEmpty()) {
            for (slot in slots) {
                ops.snooze(slot, minutes, null)
                ops.refreshSlot(slot, dropAll = true)
            }
        } else {
            for (s in sections) for (slot in s.slots) ops.snooze(slot, minutes, PersonSlots.personIdOf(s.key))
            for (slot in sections.flatMap { it.slots }.distinct()) {
                ops.refreshSlot(slot, drop = sections.filter { slot in it.slots }.map { it.key })
            }
        }
        ops.reconcile()
    }
}

// ====================================================================== UI

private data class AlarmData(val sections: List<AlarmSection>, val people: List<PersonEntity>, val singlePerson: Boolean)

private suspend fun loadAlarm(g: AppGraph, slots: LongArray): AlarmData {
    val meds = g.db.medications().all().associateBy { it.id }
    val people = g.repo.everyoneShown()
    val pending = slots.toList().associateWith { g.repo.alertPendingInSlot(it) }
    return AlarmData(AlarmSections.build(pending, meds, people), people, people.count { !it.deleted } <= 1)
}

private sealed interface Outcome {
    data class Logged(val ids: Set<String>) : Outcome
    data object Refused : Outcome
}

/** A section on screen; [logged] = taken here (collapsed to "Logged · Uno"). */
private data class Shown(val section: AlarmSection, val logged: Boolean)

@Composable
private fun AlarmScreen(
    slots: LongArray, snoozeMinutes: Int, isTest: Boolean,
    namesOnLockScreen: Boolean, appLockEnabled: Boolean,
    keepOpen: (keep: Boolean, slots: LongArray) -> Unit, done: () -> Unit,
) {
    val context = LocalContext.current
    val g = context.graph
    var busy by remember { mutableStateOf(false) }
    // Privacy over the lock screen (Settings → Privacy). Polled: the user may unlock while it rings, and there
    // is no public keyguard-state callback. Any error reads as "unlocked", i.e. today's behaviour (names).
    val keyguardLocked by produceState(isKeyguardLocked(context)) {
        while (true) {
            value = isKeyguardLocked(context)
            delay(1_000)
        }
    }
    val showNames = LockPolicy.alarmShowsNames(namesOnLockScreen, appLockEnabled, keyguardLocked)
    // Re-read on the same 1 s poll: a dose logged elsewhere, a synced change, or a section taken here.
    // A failed read keeps the last lines (and, before the first one, the guarded v0.6 buttons).
    val data by produceState<AlarmData?>(null, slots.toList()) {
        if (slots.isEmpty()) return@produceState
        while (true) {
            value = runCatching { loadAlarm(g, slots) }.getOrNull() ?: value
            delay(1_000)
        }
    }
    val outcomes = remember { mutableStateMapOf<String, Outcome>() }
    val lastSeen = remember { mutableStateMapOf<String, AlarmSection>() }
    LaunchedEffect(data) { data?.sections?.forEach { lastSeen[it.key] = it } }

    val people = data?.people.orEmpty()
    val singlePerson = data?.singlePerson ?: true
    val live = data?.sections.orEmpty()
    val liveKeys = live.map { it.key }.toSet()
    val shown: List<Shown> = (
        live.map { s -> Shown(s, (outcomes[s.key] as? Outcome.Logged)?.let { (s.ids - it.ids).isEmpty() } == true) } +
            outcomes.filter { it.value is Outcome.Logged && it.key !in liveKeys }.mapNotNull { lastSeen[it.key]?.let { s -> Shown(s, true) } }
        ).sortedWith(PersonSlots.comparator(people) { it.section.key })
    val multi = shown.size >= 2
    // Every section was logged (here, or the rest elsewhere meanwhile): nothing left to show.
    val allLogged = shown.isNotEmpty() && shown.all { it.logged }
    LaunchedEffect(allLogged) { if (allLogged) done() }

    val ops = remember {
        object : SlotActionOps {
            override suspend fun takeShown(ids: List<String>) = g.repo.takeShown(ids)
            override suspend fun takeAllInSlotOrNull(plannedAt: Long) = g.repo.takeAllInSlotOrNull(plannedAt)
            override suspend fun snooze(plannedAt: Long, minutes: Int, personId: String?) = g.repo.snoozeSlot(plannedAt, minutes, personId)
            override fun silence() = AlarmService.silence(context)
            override suspend fun refreshSlot(plannedAt: Long, drop: Collection<String>, dropAll: Boolean) = g.scheduler.refreshSlot(plannedAt, drop, dropAll)
            override suspend fun reconcile() = g.scheduler.reconcile()
        }
    }
    val res = LocalResources.current
    fun label(p: PersonEntity?): String = PersonLabel.display(p, people) { n -> res.getString(R.string.person_numbered_fallback, n) }

    /** Takes one section; the page closes once nothing else is left to log. */
    fun take(s: AlarmSection?) {
        if (busy) return
        busy = true
        val others = shown.filter { !it.logged && it.section.key != s?.key }
        // Other people still to log: the page outlives the sound this tap stops.
        if (others.isNotEmpty()) keepOpen(true, slots)
        // App-wide scope: closing this screen must not cut the database write short.
        g.scope.launch {
            val ok = runCatching { if (s != null) AlarmActions.take(s, ops) else AlarmActions.takeSlots(slots.toList(), ops) }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                busy = false
                val key = s?.key ?: ""
                outcomes[key] = if (ok) Outcome.Logged(s?.ids.orEmpty().toSet()) else Outcome.Refused
                // Refused: the page stays (the hold too: an earlier section may already have stopped the sound).
                if (ok && others.isEmpty()) done()
            }
        }
    }

    fun snoozeRest() {
        if (busy) return
        busy = true
        val rest = shown.filter { !it.logged }.map { it.section }
        g.scope.launch { runCatching { AlarmActions.snooze(rest, slots.toList(), snoozeMinutes, ops) } }
        done()
    }

    BackHandler { AlarmService.silence(context); done() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.heightIn(min = 24.dp))
        Icon(Icons.Filled.Alarm, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        Text(
            if (slots.isNotEmpty()) formatTime(context, slots.last()) else formatTime(context, System.currentTimeMillis()),
            style = MaterialTheme.typography.displayLarge,
        )
        Text(
            stringResource(
                when {
                    isTest -> R.string.alarm_test_title
                    singlePerson && !multi -> R.string.alarm_title
                    else -> R.string.alarm_people_title
                },
            ),
            style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (isTest) {
            Text(stringResource(R.string.alarm_test_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        if (multi) {
            Text(stringResource(R.string.alarm_people_hint), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        val one = shown.singleOrNull()?.section
        if (!multi && one != null) PersonHeading(one.person, label(one.person))
        if (!showNames && shown.any { !it.logged }) {
            if (!multi) {
                val count = one?.meds?.size ?: 0
                if (count > 0) Text(
                    if (singlePerson) pluralStringResource(R.plurals.lock_alarm_count_due, count, count)
                    else pluralStringResource(R.plurals.lock_alarm_count_person, count, count, label(one?.person)),
                    style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                )
            }
            TextButton(onClick = {
                val activity = context as? Activity
                if (activity != null) runCatching {
                    context.getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(activity, null)
                }
            }) { Text(stringResource(R.string.lock_alarm_show)) }
        }
        if (!multi && showNames && one != null) MedLines(one.meds)
        if (!multi && outcomes[one?.key ?: ""] == Outcome.Refused) RefusedText()

        if (multi) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            for (item in shown) {
                val s = item.section
                val name = label(s.person)
                if (item.logged) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.alarm_logged_person, name), style = MaterialTheme.typography.titleMedium)
                    }
                } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PersonHeading(s.person, name)
                    if (showNames) MedLines(s.meds)
                    else Text(
                        pluralStringResource(R.plurals.lock_alarm_count_person, s.meds.size, s.meds.size, name),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    if (outcomes[s.key] == Outcome.Refused) RefusedText()
                    val desc = pluralStringResource(
                        R.plurals.alarm_take_person_desc, s.meds.size, s.meds.size, name, formatTime(context, s.slots.lastOrNull() ?: System.currentTimeMillis()),
                    )
                    Button(
                        onClick = { take(s) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = desc },
                    ) {
                        Text(pluralStringResource(R.plurals.alarm_take_person, s.meds.size, s.meds.size, name), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        Spacer(Modifier.heightIn(min = 16.dp))
        if (isTest) {
            Button(onClick = { AlarmService.silence(context); done() }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                Text(stringResource(R.string.alarm_stop), style = MaterialTheme.typography.titleMedium)
            }
        } else {
            if (!multi) Button(
                onClick = { take(one) },
                enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
            ) {
                Text(
                    if (singlePerson || one == null) stringResource(R.string.action_take_all)
                    else pluralStringResource(R.plurals.alarm_take_person, one.meds.size, one.meds.size, label(one.person)),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            OutlinedButton(
                onClick = { snoozeRest() },
                enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Text(
                    if (shown.any { it.logged }) stringResource(R.string.alarm_snooze_rest, snoozeMinutes)
                    else stringResource(R.string.action_snooze_n, snoozeMinutes),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { AlarmService.silence(context); done() }) { Text(stringResource(R.string.alarm_silence)) }
                TextButton(onClick = {
                    AlarmService.silence(context)
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            .putExtra(MainActivity.EXTRA_FROM_REMINDER, true),
                    )
                    done()
                }) { Text(stringResource(R.string.action_open)) }
            }
            Text(
                stringResource(R.string.alarm_silence_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}

/** The v0.6 medicine lines. */
@Composable
private fun MedLines(meds: List<MedicationEntity>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (m in meds) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MedDot(m.colorArgb)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        listOf(m.name, m.strength).filter { it.isNotBlank() }.joinToString(" "),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        Notifications.formatAmount(m) + (m.instructions.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RefusedText() {
    Text(
        stringResource(R.string.notif_take_refused),
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * Whose doses these are: a rounded-square badge (1–2 characters, never colour alone) and the label as text, read as one
 * heading. An unknown person shows "?" and the hint to update every device; it still rings.
 */
@Composable
private fun PersonHeading(person: PersonEntity?, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics(mergeDescendants = true) { heading() },
        ) {
            val bg = person?.colorArgb?.let { Color(it.toInt()) } ?: MaterialTheme.colorScheme.secondaryContainer
            val fg = if (person?.colorArgb == null) MaterialTheme.colorScheme.onSecondaryContainer else readableOn(bg)
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(bg).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(PersonLabel.badge(label), color = fg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.headlineSmall)
        }
        if (person == null) {
            Text(
                stringResource(R.string.person_unknown_hint),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}

/** Black or white, whichever contrasts more with [bg] (WCAG relative luminance). */
private fun readableOn(bg: Color): Color {
    val l = bg.luminance()
    return if ((l + 0.05f) / 0.05f >= 1.05f / (l + 0.05f)) Color.Black else Color.White
}
