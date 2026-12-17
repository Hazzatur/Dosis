package com.hazzatur.dosis.ui.people

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.ui.common.rememberPeopleView
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.name_prompt_body
import com.hazzatur.dosis.ui.res.name_prompt_later
import com.hazzatur.dosis.ui.res.name_prompt_move_hint
import com.hazzatur.dosis.ui.res.name_prompt_privacy
import com.hazzatur.dosis.ui.res.name_prompt_title
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Reads every input of [NamePromptRule] now (never throws: any error = don't show). */
internal suspend fun AppServices.namePromptInputs(settings: AppSettings, ringing: Boolean): NamePromptInputs {
    val def = repo.person(PersonEntity.DEFAULT_ID) ?: PersonEntity.DEFAULT
    val configured = syncConfigured()
    return NamePromptInputs(
        promptDone = settings.personPromptDone,
        defaultName = def.name,
        defaultLiveMeds = db.medications().all().count { it.personId == PersonEntity.DEFAULT_ID },
        syncConfigured = configured,
        fullPullDone = if (configured) fullPullDone() else true,
        ringing = ringing,
    )
}

/**
 * The one-time naming prompt after the v0.7 upgrade (plan §6, DECIDED 7, RT C2). DosisRoot composes it, so it only
 * appears after the app lock and the setup wizard; it never shows while a reminder rings. Save names the default
 * person; Later sets `personPromptDone` (the gates before a 2nd person / sync still ask for the name). Back = ask
 * again next time.
 */
@Composable
fun NamePromptHost(settings: AppSettings) {
    val s = LocalServices.current
    val scope = rememberCoroutineScope()
    val ringing by s.reminders.ringing.collectAsState()
    val view = rememberPeopleView()
    val noSync = remember { MutableStateFlow(SyncUiStatus()) }
    val status by (s.sync?.status ?: noSync).collectAsState()
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val inputs by produceState<NamePromptInputs?>(null, settings.personPromptDone, view, ringing, status.configured, status.lastSuccessAt) {
        value = runCatching { s.namePromptInputs(settings, ringing) }.getOrNull()
    }
    val i = inputs ?: return
    if (dismissed || !NamePromptRule.shouldShow(i)) return

    val samples = NamePromptRule.sampleMeds(view.meds, i.syncConfigured)
    val intro = listOfNotNull(
        stringResource(Res.string.name_prompt_body),
        samples.takeIf { it.isNotEmpty() }?.joinToString(", "),
        stringResource(Res.string.name_prompt_move_hint),
        stringResource(Res.string.name_prompt_privacy),
    )
    PersonFormDialog(
        existing = view.person(PersonEntity.DEFAULT_ID) ?: PersonEntity.DEFAULT,
        everyone = view.everyone,
        title = stringResource(Res.string.name_prompt_title),
        intro = intro,
        showColor = false,
        dismissText = stringResource(Res.string.name_prompt_later),
        onDismiss = { dismissed = true },
        onDismissButton = {
            dismissed = true
            scope.launch { runCatching { s.settings.setPersonPromptDone(true) } }
        },
        onSave = { input ->
            if (!saving) {
                saving = true
                dismissed = true
                scope.launch {
                    runCatching {
                        withContext(NonCancellable) {
                            s.nameDefaultPerson(input)
                            s.settings.setPersonPromptDone(true)
                        }
                    }
                    saving = false
                }
            }
        },
    )
}
