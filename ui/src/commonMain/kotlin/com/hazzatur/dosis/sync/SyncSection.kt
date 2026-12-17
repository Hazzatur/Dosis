package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncSwitchWarning
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.platform.rememberClipboardText
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.shared.sync.SyncUrl
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.announceChanges
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.restore_count_doses
import com.hazzatur.dosis.ui.res.restore_count_meds
import com.hazzatur.dosis.ui.res.connect_collision
import com.hazzatur.dosis.ui.res.connect_local_name
import com.hazzatur.dosis.ui.res.connect_local_whose_body
import com.hazzatur.dosis.ui.res.connect_local_whose_title
import com.hazzatur.dosis.ui.res.people_label
import com.hazzatur.dosis.ui.res.people_label_help
import com.hazzatur.dosis.ui.res.people_label_taken
import com.hazzatur.dosis.ui.res.ring_prompt_title
import com.hazzatur.dosis.ui.res.ring_stale_everyone
import com.hazzatur.dosis.ui.res.sync_old_server
import com.hazzatur.dosis.ui.res.sync_allow_local_network
import com.hazzatur.dosis.ui.res.sync_back
import com.hazzatur.dosis.ui.res.sync_backup_failed
import com.hazzatur.dosis.ui.res.sync_banner_reminders_off
import com.hazzatur.dosis.ui.res.sync_banner_turn_on
import com.hazzatur.dosis.ui.res.sync_cancel
import com.hazzatur.dosis.ui.res.sync_checking
import com.hazzatur.dosis.ui.res.sync_clock_skew
import com.hazzatur.dosis.ui.res.sync_close
import com.hazzatur.dosis.ui.res.sync_confirm_backup
import com.hazzatur.dosis.ui.res.sync_confirm_connect
import com.hazzatur.dosis.ui.res.sync_confirm_counts
import com.hazzatur.dosis.ui.res.sync_confirm_merge
import com.hazzatur.dosis.ui.res.sync_confirm_title
import com.hazzatur.dosis.ui.res.sync_confirm_trust
import com.hazzatur.dosis.ui.res.sync_connect
import com.hazzatur.dosis.ui.res.sync_connect_intro
import com.hazzatur.dosis.ui.res.sync_connect_title
import com.hazzatur.dosis.ui.res.sync_connected_first_failed
import com.hazzatur.dosis.ui.res.sync_connected_ok
import com.hazzatur.dosis.ui.res.sync_disconnect
import com.hazzatur.dosis.ui.res.sync_disconnect_and_delete
import com.hazzatur.dosis.ui.res.sync_disconnect_body
import com.hazzatur.dosis.ui.res.sync_disconnect_delete
import com.hazzatur.dosis.ui.res.sync_disconnect_delete_failed
import com.hazzatur.dosis.ui.res.sync_disconnect_delete_warning
import com.hazzatur.dosis.ui.res.sync_disconnect_title
import com.hazzatur.dosis.ui.res.sync_error_cleartext
import com.hazzatur.dosis.ui.res.sync_error_generic
import com.hazzatur.dosis.ui.res.sync_error_protocol
import com.hazzatur.dosis.ui.res.sync_error_redirect
import com.hazzatur.dosis.ui.res.sync_error_tls
import com.hazzatur.dosis.ui.res.sync_last_success
import com.hazzatur.dosis.ui.res.sync_never_synced
import com.hazzatur.dosis.ui.res.sync_next
import com.hazzatur.dosis.ui.res.sync_next_hint
import com.hazzatur.dosis.ui.res.sync_now
import com.hazzatur.dosis.ui.res.sync_off_body
import com.hazzatur.dosis.ui.res.sync_paste_code
import com.hazzatur.dosis.ui.res.sync_paste_code_missing
import com.hazzatur.dosis.ui.res.sync_paste_hint
import com.hazzatur.dosis.ui.res.sync_privacy_note
import com.hazzatur.dosis.ui.res.sync_progress_backup
import com.hazzatur.dosis.ui.res.sync_progress_first_sync
import com.hazzatur.dosis.ui.res.sync_reenter_token
import com.hazzatur.dosis.ui.res.sync_reenter_token_body
import com.hazzatur.dosis.ui.res.sync_reminders_here
import com.hazzatur.dosis.ui.res.sync_reminders_here_off
import com.hazzatur.dosis.ui.res.sync_reminders_here_on
import com.hazzatur.dosis.ui.res.sync_reminders_off_body
import com.hazzatur.dosis.ui.res.sync_reminders_off_but_stale
import com.hazzatur.dosis.ui.res.sync_reminders_off_confirm
import com.hazzatur.dosis.ui.res.sync_reminders_off_title
import com.hazzatur.dosis.ui.res.sync_ring_no
import com.hazzatur.dosis.ui.res.sync_ring_question
import com.hazzatur.dosis.ui.res.sync_ring_yes
import com.hazzatur.dosis.ui.res.sync_save
import com.hazzatur.dosis.ui.res.sync_save_failed
import com.hazzatur.dosis.ui.res.sync_server_host
import com.hazzatur.dosis.ui.res.sync_state_auth_failed
import com.hazzatur.dosis.ui.res.sync_state_needs_local_network
import com.hazzatur.dosis.ui.res.sync_state_offline
import com.hazzatur.dosis.ui.res.sync_state_ok
import com.hazzatur.dosis.ui.res.sync_state_rate_limited
import com.hazzatur.dosis.ui.res.sync_state_syncing
import com.hazzatur.dosis.ui.res.sync_state_token_unreadable
import com.hazzatur.dosis.ui.res.sync_test_ok
import com.hazzatur.dosis.ui.res.sync_test_unauthorized
import com.hazzatur.dosis.ui.res.sync_test_unreachable
import com.hazzatur.dosis.ui.res.sync_title_experimental
import com.hazzatur.dosis.ui.res.sync_token_hide
import com.hazzatur.dosis.ui.res.sync_token_invalid
import com.hazzatur.dosis.ui.res.sync_token_label
import com.hazzatur.dosis.ui.res.sync_token_show
import com.hazzatur.dosis.ui.res.sync_url_debug_hint
import com.hazzatur.dosis.ui.res.sync_url_empty
import com.hazzatur.dosis.ui.res.sync_url_https_only
import com.hazzatur.dosis.ui.res.sync_url_https_only_debug
import com.hazzatur.dosis.ui.res.sync_url_invalid
import com.hazzatur.dosis.ui.res.sync_url_label
import com.hazzatur.dosis.ui.res.sync_url_query
import com.hazzatur.dosis.ui.res.sync_url_userinfo
import com.hazzatur.dosis.ui.res.sync_warning_other_source
import com.hazzatur.dosis.ui.res.sync_warning_same_server
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Settings → Data → Sync with your own server (experimental, off by default). Nothing where the build has no sync. */
@Composable
fun SyncSection() {
    val services = LocalServices.current
    val sync = services.sync ?: return
    val status by sync.status.collectAsState()
    val settings by services.settings.flow.collectAsState(initial = null)
    var connectOpen by remember { mutableStateOf(false) }

    Text(stringResource(Res.string.sync_title_experimental), style = MaterialTheme.typography.labelLarge)
    if (!status.configured) {
        Text(stringResource(Res.string.sync_off_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { connectOpen = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(stringResource(Res.string.sync_connect))
        }
    } else {
        ConnectedPanel(sync, status, remindersHere = settings?.remindersOnThisDevice ?: true)
    }
    if (connectOpen) ConnectDialog(sync, onDismiss = { connectOpen = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectedPanel(sync: SyncUi, status: SyncUiStatus, remindersHere: Boolean) {
    val services = LocalServices.current
    val scope = rememberCoroutineScope()
    var confirmOff by remember { mutableStateOf(false) }
    var disconnectOpen by remember { mutableStateOf(false) }
    var tokenOpen by remember { mutableStateOf(false) }
    // Android 17+: ACCESS_LOCAL_NETWORK; null where the platform has no such permission.
    val askLocalNetwork = sync.rememberLocalNetworkRequest { granted -> if (granted) sync.onLocalNetworkGranted() }

    Text(stringResource(Res.string.sync_server_host, status.serverHost.orEmpty()), style = MaterialTheme.typography.bodyMedium)
    val last = status.lastSuccessAt
    Text(
        if (last != null) stringResource(Res.string.sync_last_success, relative(services, last)) else stringResource(Res.string.sync_never_synced),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val (message, isProblem) = statusMessage(status)
    if (message != null) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        when (status.state) {
            SyncUiState.AUTH_FAILED -> Button(onClick = { tokenOpen = true }) { Text(stringResource(Res.string.sync_reenter_token)) }
            SyncUiState.NEEDS_LOCAL_NETWORK -> if (askLocalNetwork != null) {
                Button(onClick = askLocalNetwork) { Text(stringResource(Res.string.sync_allow_local_network)) }
            }
            else -> {}
        }
        OutlinedButton(
            onClick = { scope.launch { sync.syncNow() } },
            enabled = status.state != SyncUiState.SYNCING && status.state != SyncUiState.AUTH_FAILED,
        ) { Text(stringResource(Res.string.sync_now)) }
        ShowConnectCodeEntry()
        TextButton(onClick = { disconnectOpen = true }) { Text(stringResource(Res.string.sync_disconnect)) }
    }

    val setHere: (Boolean) -> Unit = { on ->
        if (on) scope.launch { sync.setRemindersOnThisDevice(true) } else confirmOff = true
    }
    Row(
        Modifier.fillMaxWidth().toggleable(value = remindersHere, role = Role.Switch, onValueChange = setHere).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.sync_reminders_here), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (remindersHere) Res.string.sync_reminders_here_on else Res.string.sync_reminders_here_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = remindersHere, onCheckedChange = null)
    }
    // v0.7: one switch per person under the master switch (2+ people, master on); one-person households see v0.6.
    val ring = rememberRingState()
    if (ring != null && ring.showSwitches) RingSwitches(ring)
    val stale = !ringsHereHonoured(status, services.nowMs())
    when (RingChoice.staleLine(stale, remindersHere, ring?.people.orEmpty(), ring?.muted.orEmpty())) {
        RingChoice.StaleLine.EVERYONE ->
            Text(stringResource(Res.string.ring_stale_everyone), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        RingChoice.StaleLine.MASTER_OFF ->
            Text(stringResource(Res.string.sync_reminders_off_but_stale), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        RingChoice.StaleLine.NONE -> {}
    }
    // v0.7: the server refused people (a v0.6 server): names stay here, other devices show "?" (plan §4.6, UX).
    val oldServer = sync.peopleSync()?.oldServer?.collectAsState()?.value == true
    if (oldServer) {
        Text(stringResource(Res.string.sync_old_server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text(stringResource(Res.string.sync_reminders_off_title)) },
            text = { Text(stringResource(Res.string.sync_reminders_off_body)) },
            confirmButton = {
                TextButton(onClick = { confirmOff = false; scope.launch { sync.setRemindersOnThisDevice(false) } }) {
                    Text(stringResource(Res.string.sync_reminders_off_confirm))
                }
            },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text(stringResource(Res.string.sync_cancel)) } },
        )
    }
    if (disconnectOpen) DisconnectDialog(sync, onDismiss = { disconnectOpen = false })
    if (tokenOpen) TokenDialog(sync, onDismiss = { tokenOpen = false })
}

private fun AppServices.nowMs(): Long = clock.now().toEpochMilliseconds()

/** The local people for the connect label's suggestion and "taken" check; empty on a read error (prepare re-checks). */
private suspend fun localPeopleOrEmpty(services: AppServices): List<PersonEntity> = try {
    services.repo.everyone()
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    emptyList()
}

/** Same rule as SyncController.isConnected, from the status flow. */
private fun ringsHereHonoured(s: SyncUiStatus, now: Long): Boolean =
    SyncUi.connectedForReminders(s.configured, s.state == SyncUiState.AUTH_FAILED, s.lastSuccessAt, now)

@Composable
private fun relative(services: AppServices, at: Long): String = dateTimeText.relativeTime(at, services.nowMs())

/** (text, isProblem) for the current state. */
@Composable
private fun statusMessage(s: SyncUiStatus): Pair<String?, Boolean> = when (s.state) {
    SyncUiState.OFF, SyncUiState.IDLE -> null to false
    SyncUiState.SYNCING -> stringResource(Res.string.sync_state_syncing) to false
    SyncUiState.OK -> stringResource(Res.string.sync_state_ok) to false
    SyncUiState.OFFLINE -> stringResource(offlineText(s.errorCode, Res.string.sync_state_offline)) to true
    SyncUiState.AUTH_FAILED -> stringResource(if (s.errorCode == "token_unreadable") Res.string.sync_state_token_unreadable else Res.string.sync_state_auth_failed) to true
    SyncUiState.NEEDS_LOCAL_NETWORK -> stringResource(Res.string.sync_state_needs_local_network) to true
    SyncUiState.ERROR -> errorText(s.errorCode) to true
}

/** OFFLINE codes with their own message; [default] for plain "can't reach". Retry/back-off is the same for all. */
private fun offlineText(code: String?, default: StringResource): StringResource = when (code) {
    "rate_limited" -> Res.string.sync_state_rate_limited
    "tls" -> Res.string.sync_error_tls
    "cleartext" -> Res.string.sync_error_cleartext
    else -> default
}

@Composable
private fun errorText(code: String?): String = when (code) {
    "redirect" -> stringResource(Res.string.sync_error_redirect)
    "unsupported_protocol" -> stringResource(Res.string.sync_error_protocol)
    else -> stringResource(Res.string.sync_error_generic, code ?: "?")
}

@Composable
private fun testFailureText(r: SyncTestResult): String = when (r) {
    is SyncTestResult.BadUrl -> when (r.problem) {
        SyncUrl.Problem.EMPTY -> stringResource(Res.string.sync_url_empty)
        // Release builds connect over https only; debug builds also allow a plain-http test server.
        SyncUrl.Problem.CLEARTEXT_NOT_ALLOWED -> stringResource(
            if (LocalServices.current.platform.isDebug) Res.string.sync_url_https_only_debug else Res.string.sync_url_https_only,
        )
        SyncUrl.Problem.HAS_USERINFO -> stringResource(Res.string.sync_url_userinfo)
        SyncUrl.Problem.HAS_QUERY_OR_FRAGMENT -> stringResource(Res.string.sync_url_query)
        else -> stringResource(Res.string.sync_url_invalid)
    }
    SyncTestResult.BadToken -> stringResource(Res.string.sync_token_invalid)
    SyncTestResult.NeedsLocalNetwork -> stringResource(Res.string.sync_state_needs_local_network)
    is SyncTestResult.Failed -> when (r.state) {
        SyncUiState.AUTH_FAILED -> stringResource(Res.string.sync_test_unauthorized)
        SyncUiState.OFFLINE -> stringResource(offlineText(r.code, Res.string.sync_test_unreachable))
        else -> errorText(r.code)
    }
    is SyncTestResult.Ok -> ""
}

private enum class Step { ENTER, CONFIRM, WORKING, DONE }

@Composable
private fun ConnectDialog(sync: SyncUi, onDismiss: () -> Unit) {
    val services = LocalServices.current
    val platform = services.platform
    val scope = rememberCoroutineScope()
    val clipboard = rememberClipboardText()
    var step by remember { mutableStateOf(Step.ENTER) }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<SyncTestResult?>(null) }
    var pasteMissing by remember { mutableStateOf(false) }
    var preflight by remember { mutableStateOf<SyncPreflight?>(null) }
    var ringHere by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // v0.7 (plan §4.7, lead Q2): collision probe + re-key of a never-synced default person, before the first upload.
    val connectPeople = remember(services) { ConnectPeople(services.repo) }
    var peoplePlan by remember { mutableStateOf<ConnectPeople.Plan?>(null) }
    var personName by remember { mutableStateOf("") }
    // v0.8 item 5: the re-keyed person's short label, like PersonFormDialog. Not edited = follows the name's suggestion.
    var personLabel by remember { mutableStateOf("") }
    var labelEdited by remember { mutableStateOf(false) }
    var localPeople by remember { mutableStateOf<List<PersonEntity>>(emptyList()) }
    var connectedOk by remember { mutableStateOf(false) }
    // Android 17+: ACCESS_LOCAL_NETWORK; null where the platform has no such permission.
    val askLocalNetwork = sync.rememberLocalNetworkRequest { test = null }

    // A connect code is split into the fields only when pasted (ConnectInput.pastedCode) or on Next.
    fun onUrlChange(new: String) {
        val code = ConnectInput.pastedCode(url, new)
        if (code != null) { url = code.first; token = code.second } else url = new
        test = null
        pasteMissing = false
    }
    fun onTokenChange(new: String) {
        val code = ConnectInput.pastedCode(token, new)
        if (code != null) { url = code.first; token = code.second } else token = new.trim()
        test = null
        pasteMissing = false
    }
    fun pasteCode() {
        scope.launch {
            val text = runCatching { clipboard.read() }.getOrNull()
            val code = text?.let(SyncUrl::parseConnectString)
            if (code == null) {
                pasteMissing = true
            } else {
                url = code.first
                token = code.second
                pasteMissing = false
            }
            test = null
        }
    }
    // Next: split a code still whole in a field, then test the connection (never while typing).
    fun next() {
        if (checking) return
        val (u, t) = ConnectInput.resolve(url, token)
        url = u
        token = t
        test = null
        checking = true
        scope.launch {
            val r = sync.testConnection(u, t)
            checking = false
            test = r
            if (r is SyncTestResult.Ok) {
                preflight = null
                step = Step.CONFIRM
                peoplePlan = null
                preflight = runCatching { sync.preflight(r.url, t) }.getOrNull() ?: SyncPreflight(0, 0, SyncSwitchWarning.OTHER_SOURCE)
                connectPeople.plan().also { plan ->
                    if (plan.rekey) {
                        val people = localPeopleOrEmpty(services)
                        localPeople = people
                        if (personName.isBlank()) {
                            personName = plan.currentName
                            // AU22/RT M1: a stored label that is just the name's suggestion keeps following the name.
                            val stored = people.firstOrNull { it.id == PersonEntity.DEFAULT_ID }?.label?.trim().orEmpty()
                            labelEdited = stored.isNotEmpty() && stored != PersonRules.suggestLabel(plan.currentName, people, PersonEntity.DEFAULT_ID)
                            personLabel = if (labelEdited) stored else ""
                        }
                    }
                    peoplePlan = plan
                }
            }
        }
    }

    val ok = test as? SyncTestResult.Ok
    val suggestedLabel = PersonRules.suggestLabel(personName, localPeople, PersonEntity.DEFAULT_ID)
    val shownLabel = if (labelEdited) personLabel else suggestedLabel
    // Blank = the suggestion (shown as the placeholder); only a label taken among the LOCAL people blocks Connect.
    val labelTaken = shownLabel.isNotBlank() &&
        PersonRules.labelError(shownLabel, localPeople, PersonEntity.DEFAULT_ID) == PersonRules.LabelError.TAKEN
    val strings = object {
        val backup = stringResource(Res.string.sync_progress_backup)
        val first = stringResource(Res.string.sync_progress_first_sync)
        val backupFailed = stringResource(Res.string.sync_backup_failed)
        val saveFailed = stringResource(Res.string.sync_save_failed)
        val connectedOk = stringResource(Res.string.sync_connected_ok)
        val connectedLater = stringResource(Res.string.sync_connected_first_failed)
        val checking = stringResource(Res.string.sync_checking)
        val collision = stringResource(Res.string.connect_collision)
        val unreachable = stringResource(Res.string.sync_test_unreachable)
    }

    AlertDialog(
        onDismissRequest = { if (step != Step.WORKING) onDismiss() },
        title = { Text(stringResource(if (step == Step.CONFIRM) Res.string.sync_confirm_title else Res.string.sync_connect_title)) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (step) {
                    Step.ENTER -> {
                        Text(stringResource(Res.string.sync_connect_intro), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { pasteCode() }, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                            Icon(DosisIcons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(Res.string.sync_paste_code))
                        }
                        // Android: "Scan QR code" (SettingsSlots). A scanned code fills the fields like a paste; never Next.
                        LocalSettingsSlots.current.ConnectScan(enabled = !checking) { text ->
                            ConnectInput.pastedCode("", text)?.let { (u, t) ->
                                url = u
                                token = t
                                pasteMissing = false
                                test = null
                            }
                        }
                        if (pasteMissing) {
                            Text(stringResource(Res.string.sync_paste_code_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        OutlinedTextField(
                            value = url,
                            onValueChange = ::onUrlChange,
                            enabled = !checking,
                            label = { Text(stringResource(Res.string.sync_url_label)) },
                            placeholder = { Text("https://dosis.example.com") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // The hint names the Android emulator's host address: Android debug builds only.
                        if (platform.isDebug && platform.isAndroid) {
                            Text(stringResource(Res.string.sync_url_debug_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedTextField(
                            value = token,
                            onValueChange = ::onTokenChange,
                            enabled = !checking,
                            label = { Text(stringResource(Res.string.sync_token_label)) },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                            trailingIcon = {
                                IconButton(onClick = { showToken = !showToken }) {
                                    Icon(
                                        if (showToken) DosisIcons.Filled.VisibilityOff else DosisIcons.Filled.Visibility,
                                        contentDescription = stringResource(if (showToken) Res.string.sync_token_hide else Res.string.sync_token_show),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(stringResource(Res.string.sync_paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val t = test
                        when {
                            checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(stringResource(Res.string.sync_checking), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            }
                            t != null && t !is SyncTestResult.Ok -> {
                                Text(testFailureText(t), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                if (t is SyncTestResult.NeedsLocalNetwork && askLocalNetwork != null) {
                                    Button(onClick = askLocalNetwork) { Text(stringResource(Res.string.sync_allow_local_network)) }
                                }
                            }
                            !ConnectInput.canProceed(url, token) ->
                                Text(stringResource(Res.string.sync_next_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Step.CONFIRM -> {
                        val p = preflight
                        ok?.let { t ->
                            Text(stringResource(Res.string.sync_test_ok, t.version), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                            if (kotlin.math.abs(t.clockSkewMs) > 5 * 60_000L) {
                                Text(stringResource(Res.string.sync_clock_skew), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        // Always (H3): the whole record goes to this host; it could come from someone else's code.
                        Text(stringResource(Res.string.sync_confirm_trust, ok?.host.orEmpty()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        if (p == null) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                        } else {
                            Text(
                                stringResource(
                                    Res.string.sync_confirm_counts,
                                    pluralStringResource(Res.plurals.restore_count_meds, p.medicines, p.medicines),
                                    pluralStringResource(Res.plurals.restore_count_doses, p.loggedDoses, p.loggedDoses),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(stringResource(Res.string.sync_confirm_merge, ok?.host.orEmpty()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(Res.string.sync_confirm_backup), style = MaterialTheme.typography.bodyMedium)
                            when (p.warning) {
                                SyncSwitchWarning.OTHER_SOURCE ->
                                    Text(stringResource(Res.string.sync_warning_other_source), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                SyncSwitchWarning.SAME_SERVER_AGAIN ->
                                    Text(stringResource(Res.string.sync_warning_same_server), style = MaterialTheme.typography.bodySmall)
                                null -> {}
                            }
                            Text(stringResource(Res.string.sync_privacy_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // DECIDED 7 + RT H3: local medicines become their own named person before anything is uploaded.
                            if (peoplePlan?.rekey == true) {
                                Text(
                                    stringResource(Res.string.connect_local_whose_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                                )
                                Text(stringResource(Res.string.connect_local_whose_body), style = MaterialTheme.typography.bodyMedium)
                                OutlinedTextField(
                                    value = personName,
                                    onValueChange = { personName = it },
                                    label = { Text(stringResource(Res.string.connect_local_name)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                // v0.8 item 5: the label the lock screen, reminders and widget show (PersonFormDialog's field).
                                OutlinedTextField(
                                    value = shownLabel,
                                    onValueChange = { labelEdited = true; personLabel = it.take(PersonRules.MAX_LABEL) },
                                    label = { Text(stringResource(Res.string.people_label)) },
                                    placeholder = if (suggestedLabel.isNotEmpty()) ({ Text(suggestedLabel) }) else null,
                                    singleLine = true,
                                    isError = labelTaken,
                                    supportingText = {
                                        if (labelTaken) {
                                            Text(stringResource(Res.string.people_label_taken), Modifier.announceChanges())
                                        } else {
                                            Text(stringResource(Res.string.people_label_help))
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Text(stringResource(Res.string.sync_ring_question), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                            ChoiceRow(stringResource(Res.string.sync_ring_yes), selected = ringHere) { ringHere = true }
                            ChoiceRow(stringResource(Res.string.sync_ring_no), selected = !ringHere) { ringHere = false }
                        }
                    }
                    Step.WORKING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Text(progress, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    Step.DONE -> {
                        outcome?.let { (text, problem) ->
                            Text(text, color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        // Post-connect prompt (plan §6, SHOULD): with 2+ people, choose whom this device rings for now.
                        if (connectedOk && ringHere) PostConnectRingPrompt()
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                Step.ENTER -> TextButton(enabled = !checking && ConnectInput.canProceed(url, token), onClick = ::next) {
                    Text(stringResource(if (checking) Res.string.sync_checking else Res.string.sync_next))
                }
                Step.CONFIRM -> TextButton(enabled = preflight != null && peoplePlan != null && (peoplePlan?.rekey != true || (personName.isNotBlank() && !labelTaken)), onClick = {
                    val t = ok ?: return@TextButton
                    step = Step.WORKING
                    progress = strings.backup
                    scope.launch {
                        val copy = runCatching { services.safetyCopies.write("pre-sync") }.getOrNull()
                        if (copy == null) {
                            // No safety copy = no merge: stop and tell the user.
                            outcome = strings.backupFailed to true
                            step = Step.DONE
                            return@launch
                        }
                        val plan = peoplePlan ?: connectPeople.plan()
                        if (plan.probe) progress = strings.checking
                        val probe = sync.peopleSync()
                        val label = shownLabel.trim().ifEmpty { suggestedLabel }
                        when (connectPeople.prepare(plan, personName, label) { probe?.probeCollisions(t.url, token) }) {
                            is ConnectPeople.Outcome.Collision -> {
                                outcome = strings.collision to true
                                step = Step.DONE
                                return@launch
                            }
                            ConnectPeople.Outcome.ProbeFailed -> {
                                outcome = strings.unreachable to true
                                step = Step.DONE
                                return@launch
                            }
                            ConnectPeople.Outcome.NameRequired -> {
                                step = Step.CONFIRM
                                return@launch
                            }
                            is ConnectPeople.Outcome.Ready -> {}
                        }
                        progress = strings.first
                        val state = sync.connect(t.url, token, t.version, ringHere)
                        outcome = when (state) {
                            null -> strings.saveFailed to true
                            SyncUiState.OK -> strings.connectedOk to false
                            else -> strings.connectedLater to true
                        }
                        connectedOk = state == SyncUiState.OK
                        step = Step.DONE
                    }
                }) { Text(stringResource(Res.string.sync_confirm_connect)) }
                Step.WORKING -> {}
                Step.DONE -> TextButton(onClick = onDismiss) { Text(stringResource(Res.string.sync_close)) }
            }
        },
        dismissButton = {
            when (step) {
                Step.ENTER -> TextButton(onClick = onDismiss) { Text(stringResource(Res.string.sync_cancel)) }
                Step.CONFIRM -> TextButton(onClick = { step = Step.ENTER; test = null }) { Text(stringResource(Res.string.sync_back)) }
                else -> {}
            }
        },
    )
}

/** After a good first sync with 2+ people: the ring switches, all on (DECIDED 9); the people shown count as announced. */
@Composable
private fun PostConnectRingPrompt() {
    val services = LocalServices.current
    val ring = rememberRingState() ?: return
    if (!ring.showSwitches) return
    LaunchedEffect(ring.people.map { it.id }) {
        RingActions.acknowledge(services, ring.people.mapTo(LinkedHashSet()) { it.id })
    }
    Text(
        stringResource(Res.string.ring_prompt_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
    RingSwitches(ring, showHeading = false)
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DisconnectDialog(sync: SyncUi, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleteToo by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<SyncDisconnectResult.DeleteFailed?>(null) }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(Res.string.sync_disconnect_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.sync_disconnect_body))
                Row(
                    Modifier.fillMaxWidth().selectable(selected = deleteToo, onClick = { deleteToo = !deleteToo }, role = Role.Checkbox),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = deleteToo, onCheckedChange = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(Res.string.sync_disconnect_delete))
                }
                if (deleteToo) Text(stringResource(Res.string.sync_disconnect_delete_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                failure?.let {
                    Text(stringResource(Res.string.sync_disconnect_delete_failed, it.code), color = MaterialTheme.colorScheme.error)
                }
                if (working) CircularProgressIndicator(Modifier.size(24.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                working = true
                scope.launch {
                    val r = sync.disconnect(deleteToo)
                    working = false
                    if (r is SyncDisconnectResult.DeleteFailed) failure = r else onDismiss()
                }
            }) { Text(stringResource(if (deleteToo) Res.string.sync_disconnect_and_delete else Res.string.sync_disconnect)) }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(stringResource(Res.string.sync_cancel)) } },
    )
}

@Composable
private fun TokenDialog(sync: SyncUi, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(Res.string.sync_reenter_token)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.sync_reenter_token_body))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim(); failed = false },
                    label = { Text(stringResource(Res.string.sync_token_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (failed) Text(stringResource(Res.string.sync_save_failed), color = MaterialTheme.colorScheme.error)
                if (working) CircularProgressIndicator(Modifier.size(24.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !working && token.isNotBlank(), onClick = {
                working = true
                scope.launch {
                    val r = sync.replaceToken(token)
                    working = false
                    if (r == null) failed = true else onDismiss()
                }
            }) { Text(stringResource(Res.string.sync_save)) }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(stringResource(Res.string.sync_cancel)) } },
    )
}

/**
 * Today banner while this device does not ring (sync connected + "Reminders on this device" off). Public so the
 * shared Today screen can show it; nothing where the build has no sync.
 */
@Composable
fun RemindersOffBanner() {
    val services = LocalServices.current
    val sync = services.sync ?: return
    val status by sync.status.collectAsState()
    val settings by services.settings.flow.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(services.nowMs()) }
    LaunchedEffect(status) { now = services.nowMs() }
    val off = settings?.remindersOnThisDevice == false
    if (!off || !SyncUi.connectedForReminders(status.configured, status.state == SyncUiState.AUTH_FAILED, status.lastSuccessAt, now)) return
    DosisCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.sync_banner_reminders_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { scope.launch { runCatching { sync.setRemindersOnThisDevice(true) } } }) {
                Text(stringResource(Res.string.sync_banner_turn_on))
            }
        }
    }
}
