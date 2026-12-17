package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.people.fullPullDone
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.ring_heading
import com.hazzatur.dosis.ui.res.ring_help
import com.hazzatur.dosis.ui.res.ring_keep
import com.hazzatur.dosis.ui.res.ring_new_person
import com.hazzatur.dosis.ui.res.ring_nobody
import com.hazzatur.dosis.ui.res.ring_off
import com.hazzatur.dosis.ui.res.ring_off_body
import com.hazzatur.dosis.ui.res.ring_off_confirm
import com.hazzatur.dosis.ui.res.ring_off_title
import com.hazzatur.dosis.ui.res.ring_on
import com.hazzatur.dosis.ui.res.ring_stale_everyone
import com.hazzatur.dosis.ui.res.sync_banner_turn_on
import com.hazzatur.dosis.ui.res.sync_cancel
import com.hazzatur.dosis.ui.res.sync_old_server_body
import com.hazzatur.dosis.ui.res.sync_old_server_title
import com.hazzatur.dosis.ui.res.sync_reminders_off_body
import com.hazzatur.dosis.ui.res.sync_reminders_off_confirm
import com.hazzatur.dosis.ui.res.sync_reminders_off_title
import com.hazzatur.dosis.ui.res.sync_test_unreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * What the ring switches and Today's ring banners need, from settings, the sync status and the people (plan §5.1/§6).
 * @property people the visible people in display order ([RingChoice.visible]); @property everyone the same list used for
 * labels and the numbered fallback; @property banners for Today (U2: `today_banner_muted` from [RingChoice.Banners.muted]).
 */
data class RingState(
    val configured: Boolean,
    val connectedFresh: Boolean,
    val master: Boolean,
    val people: List<PersonEntity>,
    val muted: Set<String>,
    val banners: RingChoice.Banners,
) {
    val showSwitches: Boolean get() = RingChoice.showSwitches(configured, master, people)
}

/**
 * The live [RingState], or null where the build has no sync or while it loads. Also does the silent part of new-person
 * detection: people made here, the default person and people of a one-person household join `knownPeople` at once;
 * people added on another device wait in [RingChoice.Banners.announce] until [RingActions.acknowledge] (DECIDED 9).
 * v0.8 (item 6): until this device's baseline is taken nobody is announced; see [RingChoice.knownUpdate].
 */
@Composable
fun rememberRingState(): RingState? {
    val services = LocalServices.current
    val sync = services.sync ?: return null
    val status by sync.status.collectAsState()
    val settings by services.settings.flow.collectAsState(initial = null)
    val people by remember(services) { services.repo.observePeople() }.collectAsState(initial = null)
    // Null until known: hiding the default person by mistake would make a 2-person household look like one person and
    // learn a new person silently.
    val defaultOwnsRows by produceState<Boolean?>(null, people) {
        value = try {
            !services.repo.personUsage(PersonEntity.DEFAULT_ID).isEmpty
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            true
        }
    }
    // Null until read = not known to be done: a synced device waits for its full pull before taking the baseline
    // (RT M2: never start at true). Re-read whenever a sync run ends or the server changes.
    val fullPull by produceState<Boolean?>(null, status.configured, status.lastSuccessAt) {
        value = services.fullPullDone()
    }
    var now by remember { mutableStateOf(services.nowMs()) }
    LaunchedEffect(status) { now = services.nowMs() }
    val s = settings ?: return null
    val all = people ?: return null
    val owns = defaultOwnsRows ?: return null
    val visible = RingChoice.visible(all, owns)
    val authFailed = status.state == SyncUiState.AUTH_FAILED
    val fresh = SyncUi.connectedForReminders(status.configured, authFailed, status.lastSuccessAt, now)
    val update = RingChoice.knownUpdate(
        visible, s.knownPeople, s.ringMutedPeople, services.repo.device, status.configured, s.remindersOnThisDevice,
        baselineDone = s.knownPeopleBaseline, fullPullDone = fullPull, authFailed = authFailed,
    )
    LaunchedEffect(update.learn, update.takeBaseline) {
        when {
            update.takeBaseline -> RingActions.learnBaseline(services, update.learn)
            update.learn.isNotEmpty() -> RingActions.acknowledge(services, update.learn)
        }
    }
    return RingState(
        configured = status.configured,
        connectedFresh = fresh,
        master = s.remindersOnThisDevice,
        people = visible,
        muted = s.ringMutedPeople,
        banners = RingChoice.banners(status.configured, fresh, s.remindersOnThisDevice, visible, s.ringMutedPeople, update.announce),
    )
}

/** The ring actions. Never throw; each re-plans reminders (Android: `ReminderScheduler.reconcile`, which also cancels a muted person's notifications). */
object RingActions {
    /** Mute / unmute one person on this device (device-local, never synced). */
    suspend fun setMuted(services: AppServices, personId: String, muted: Boolean) {
        safely { services.settings.setRingMuted(personId, muted) }
        safely { services.settings.addKnownPeople(setOf(personId)) }
        safely { services.reminders.reconcile() }
    }

    /** Ring for everyone again (the `ring_nobody` banner's "Turn on"). */
    suspend fun unmuteAll(services: AppServices, people: List<PersonEntity>) {
        people.forEach { p -> safely { services.settings.setRingMuted(p.id, false) } }
        safely { services.reminders.reconcile() }
    }

    /** The new-person notice was read (or the people were shown in the post-connect prompt). */
    suspend fun acknowledge(services: AppServices, ids: Set<String>) {
        safely { services.settings.addKnownPeople(ids) }
    }

    /**
     * Item 6: learn [ids] silently and take this device's baseline, in one write (both or neither, AP18). Leaves
     * `ringMutedPeople` alone. A failed write takes no baseline, so the next composition tries again.
     */
    suspend fun learnBaseline(services: AppServices, ids: Set<String>) {
        safely { services.settings.learnBaseline(ids) }
    }

    /** "Muting" the last person who still rings = "Reminders on this device" off (the existing dialog). */
    suspend fun masterOff(services: AppServices) {
        safely { services.sync?.setRemindersOnThisDevice(false) }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // settings unreadable: nothing changes, so the device keeps ringing (fail-open)
        }
    }
}

/**
 * The person's full name for sentences ("Stop ringing for Uno…"), its label/numbered fallback while the name is blank.
 * The fallback number is plain until U1's `person_numbered_fallback` exists (request in NOTES-Y).
 */
@Composable
internal fun ringName(person: PersonEntity, people: List<PersonEntity>): String =
    com.hazzatur.dosis.ui.common.personName(person, people)

/**
 * Settings → Sync: heading, help and one switch per person (plan §6, UX 2.6). Turning one off asks first
 * (`ring_off_*`); turning off the last one opens the "Stop ringing on this device?" dialog instead.
 */
@Composable
fun RingSwitches(state: RingState, modifier: Modifier = Modifier, showHeading: Boolean = true) {
    val services = LocalServices.current
    val scope = rememberCoroutineScope()
    var askMute by remember { mutableStateOf<PersonEntity?>(null) }
    var askMaster by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showHeading) {
            Text(stringResource(Res.string.ring_heading), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
        }
        Text(stringResource(Res.string.ring_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (p in state.people) {
            val on = RingChoice.ringsHere(p.id, state.muted)
            val toggle: (Boolean) -> Unit = { want ->
                if (want) {
                    scope.launch { RingActions.setMuted(services, p.id, false) }
                } else when (RingChoice.offAction(p.id, state.people, state.muted)) {
                    RingChoice.OffAction.CONFIRM_MUTE -> askMute = p
                    RingChoice.OffAction.CONFIRM_MASTER_OFF -> askMaster = true
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch, onValueChange = toggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PersonBadge(p, state.people, showText = false)
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ringName(p, state.people), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(if (on) Res.string.ring_on else Res.string.ring_off),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = on, onCheckedChange = null)
            }
        }
    }
    askMute?.let { p ->
        RingOffDialog(
            name = ringName(p, state.people),
            onConfirm = { askMute = null; scope.launch { RingActions.setMuted(services, p.id, true) } },
            onDismiss = { askMute = null },
        )
    }
    if (askMaster) {
        MasterOffDialog(
            onConfirm = { askMaster = false; scope.launch { RingActions.masterOff(services) } },
            onDismiss = { askMaster = false },
        )
    }
}

/** `ring_off_title/body/confirm` (destructive, error colour) with `ring_keep` as the safe choice. */
@Composable
fun RingOffDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.ring_off_title, name)) },
        text = { Text(stringResource(Res.string.ring_off_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(Res.string.ring_off_confirm, name))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.ring_keep)) } },
    )
}

/** v0.6's "Stop ringing on this device?" dialog. */
@Composable
internal fun MasterOffDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.sync_reminders_off_title)) },
        text = { Text(stringResource(Res.string.sync_reminders_off_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(Res.string.sync_reminders_off_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.sync_cancel)) } },
    )
}

/**
 * Today's ring banners, ready-made (U2 may place it next to `RemindersOffBanner()` or render [RingState.banners]
 * itself): `ring_nobody` (+ Turn on = ring for everyone again), `ring_stale_everyone`, and the DECIDED 9 notice
 * `ring_new_person` (OK / "Don't ring here" → `ring_off` confirm), one person at a time. Nothing without sync.
 * `today_banner_muted` is U2's (its string lives in strings_today).
 */
@Composable
fun RingBanners(modifier: Modifier = Modifier) {
    val services = LocalServices.current
    val state = rememberRingState() ?: return
    val b = state.banners
    if (b.isEmpty) return
    val scope = rememberCoroutineScope()
    var askMute by remember { mutableStateOf<PersonEntity?>(null) }
    var askMaster by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (b.nobody) {
            DosisCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.ring_nobody),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    TextButton(onClick = { scope.launch { RingActions.unmuteAll(services, state.people) } }) {
                        Text(stringResource(Res.string.sync_banner_turn_on))
                    }
                }
            }
        }
        if (b.staleEveryone) {
            DosisCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                Text(stringResource(Res.string.ring_stale_everyone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        b.announce.firstOrNull()?.let { p ->
            DosisCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PersonBadge(p, state.people, showText = false)
                    Spacer(Modifier.size(12.dp))
                    Text(
                        stringResource(Res.string.ring_new_person, ringName(p, state.people)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        when (RingChoice.offAction(p.id, state.people, state.muted)) {
                            RingChoice.OffAction.CONFIRM_MUTE -> askMute = p
                            RingChoice.OffAction.CONFIRM_MASTER_OFF -> askMaster = true
                        }
                    }) { Text(stringResource(Res.string.ring_off_confirm, ringName(p, state.people))) }
                    TextButton(onClick = { scope.launch { RingActions.acknowledge(services, setOf(p.id)) } }) {
                        Text(stringResource(Res.string.ok))
                    }
                }
            }
        }
    }
    askMute?.let { p ->
        RingOffDialog(
            name = ringName(p, state.people),
            onConfirm = { askMute = null; scope.launch { RingActions.setMuted(services, p.id, true) } },
            onDismiss = { askMute = null },
        )
    }
    if (askMaster) {
        MasterOffDialog(
            onConfirm = {
                askMaster = false
                scope.launch {
                    state.banners.announce.firstOrNull()?.let { RingActions.acknowledge(services, setOf(it.id)) }
                    RingActions.masterOff(services)
                }
            },
            onDismiss = { askMaster = false },
        )
    }
}

/**
 * Plan §4.6 for U1's "Add person" (before the 2nd person and every later one, when sync is configured):
 * NO_SYNC / SUPPORTED = go on; OLD_SERVER / UNREACHABLE = show [PeopleSupportDialog] and stop. Never throws.
 */
suspend fun checkAddPerson(services: AppServices): PeopleSupport {
    val sync = services.sync ?: return PeopleSupport.NO_SYNC
    return try {
        val people = sync.peopleSync()
        when {
            !sync.status.value.configured -> PeopleSupport.NO_SYNC
            people == null -> PeopleSupport.UNREACHABLE
            else -> people.checkPeopleSupport()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        PeopleSupport.UNREACHABLE
    }
}

/** The refusal of [checkAddPerson]: RT copy 10 for an old server, "can't reach the server" otherwise. */
@Composable
fun PeopleSupportDialog(result: PeopleSupport, onDismiss: () -> Unit) {
    if (result == PeopleSupport.NO_SYNC || result == PeopleSupport.SUPPORTED) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { if (result == PeopleSupport.OLD_SERVER) Text(stringResource(Res.string.sync_old_server_title)) },
        text = {
            Text(stringResource(if (result == PeopleSupport.OLD_SERVER) Res.string.sync_old_server_body else Res.string.sync_test_unreachable))
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.ok)) } },
    )
}

private fun AppServices.nowMs(): Long = clock.now().toEpochMilliseconds()
