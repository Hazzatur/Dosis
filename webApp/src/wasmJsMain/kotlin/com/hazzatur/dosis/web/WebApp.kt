package com.hazzatur.dosis.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.rememberSaveFile
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.ui.DosisRoot
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.action_take_all
import com.hazzatur.dosis.ui.res.web_backup_export
import com.hazzatur.dosis.ui.res.web_backup_nudge
import com.hazzatur.dosis.ui.res.web_cant_save_body
import com.hazzatur.dosis.ui.res.web_cant_save_title
import com.hazzatur.dosis.ui.res.computer_catch_up
import com.hazzatur.dosis.ui.res.web_error_code
import com.hazzatur.dosis.ui.res.web_first_run_data
import com.hazzatur.dosis.ui.res.web_first_run_ok
import com.hazzatur.dosis.ui.res.web_first_run_title
import com.hazzatur.dosis.ui.res.web_later
import com.hazzatur.dosis.ui.res.web_locked_body
import com.hazzatur.dosis.ui.res.web_locked_title
import com.hazzatur.dosis.ui.res.web_mobile
import com.hazzatur.dosis.ui.res.web_no_app_lock
import com.hazzatur.dosis.ui.res.web_reload
import com.hazzatur.dosis.ui.res.web_reload_body
import com.hazzatur.dosis.ui.res.web_reload_title
import com.hazzatur.dosis.ui.res.web_reminders_honesty
import com.hazzatur.dosis.ui.res.web_snooze_n
import com.hazzatur.dosis.ui.res.web_sound_locked
import com.hazzatur.dosis.ui.res.web_test_body
import com.hazzatur.dosis.ui.res.web_test_title
import com.hazzatur.dosis.ui.res.web_try_again
import com.hazzatur.dosis.ui.res.web_use_here
import com.hazzatur.dosis.ui.text.WasmDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import com.hazzatur.dosis.web.res.web_notif_person_title
import com.hazzatur.dosis.web.res.web_take_all_person
import com.hazzatur.dosis.web.res.web_take_refused
import com.hazzatur.dosis.web.res.Res as WebRes

/** The whole page: theme + bundled font around whatever [Boot] says the page is. */
@Composable
fun WebApp(fontFamily: FontFamily?) {
    val settingsStore = remember { SettingsStore(WebSettingsDataStore) }
    val settings by settingsStore.flow.collectAsState(initial = AppSettings())
    val state by Boot.state.collectAsState()
    LaunchedEffect(Unit) { markFirstFrame() }
    DosisTheme(settings) {
        val typography = MaterialTheme.typography
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme,
            typography = if (fontFamily != null) remember(typography, fontFamily) { typography.withFamily(fontFamily) } else typography,
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (val s = state) {
                    BootState.Starting -> Box(Modifier.fillMaxSize())
                    BootState.Mobile -> MessageScreen(null, stringResource(Res.string.web_mobile))
                    BootState.Locked -> MessageScreen(
                        stringResource(Res.string.web_locked_title),
                        stringResource(Res.string.web_locked_body),
                    ) { Button(onClick = Boot::useHere) { Text(stringResource(Res.string.web_use_here)) } }
                    is BootState.CantSave -> MessageScreen(
                        stringResource(Res.string.web_cant_save_title),
                        stringResource(Res.string.web_cant_save_body),
                        detail = stringResource(Res.string.web_error_code, s.code),
                    ) { OutlinedButton(onClick = ::reloadPage) { Text(stringResource(Res.string.web_try_again)) } }
                    BootState.NeedsReload -> MessageScreen(
                        stringResource(Res.string.web_reload_title),
                        stringResource(Res.string.web_reload_body),
                    ) { Button(onClick = ::reloadPage) { Text(stringResource(Res.string.web_reload)) } }
                    is BootState.Ready -> ReadyApp(s.services, settings)
                }
            }
        }
    }
}

@Composable
private fun MessageScreen(title: String?, body: String, detail: String? = null, actions: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Dosis", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            if (title != null) Text(title, style = MaterialTheme.typography.titleLarge)
            Text(body, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
}

@Composable
private fun ReadyApp(services: WebServices, settings: AppSettings) {
    var acknowledged by remember { mutableStateOf(WebPrefs.acknowledgedAt != null) }
    val slots = remember(services) { WebSettingsSlots(services) }
    CompositionLocalProvider(LocalServices provides services, LocalSettingsSlots provides slots) {
        Column(Modifier.fillMaxSize()) {
            TopBanners(services)
            // "Run setup again" shows the first-run card again (the web has no setup wizard).
            Box(Modifier.weight(1f).fillMaxWidth()) { DosisRoot(settings, onRunSetup = { acknowledged = false }) }
        }
        if (!acknowledged) FirstRunDialog {
            // v0.7 (plan §6, RT C2): a first run in this browser never sees the "whose medicines are these?" prompt.
            // A browser that used v0.6 was acknowledged already ("Run setup again" too): it keeps the prompt.
            if (WebPrefs.acknowledgedAt == null) services.scope.launch { runCatching { services.settings.setPersonPromptDone(true) } }
            WebPrefs.acknowledgedAt = services.clock.now().toEpochMilliseconds()
            acknowledged = true
            services.scope.launch { runCatching { storagePersist().await<JsBoolean>() } }
        }
    }
}

/** Over the tabs: sound-locked indicator, ringing slots, backup nudge, unsent chip. */
@Composable
private fun TopBanners(services: WebServices) {
    val soundOn by WebAlarmOutput.soundUnlocked.collectAsState()
    val ringing by services.engine.slots.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        if (!soundOn) Text(
            stringResource(Res.string.web_sound_locked),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        ringing.forEach { key(it.plannedAt, it.person) { AlarmCard(services, it) } }
        BackupNudge(services)
        UnsentChip(services)
    }
}

@Composable
private fun AlarmCard(services: WebServices, slot: WebReminderEngine.RingingSlot) {
    val time = remember(slot.plannedAt) { if (slot.test) "" else WasmDateTimeText().time(slot.plannedAt) }
    var snoozeMin by remember { mutableStateOf(10) }
    LaunchedEffect(Unit) { snoozeMin = services.settings.current().snoozeMinutes }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (slot.test) {
                Text(stringResource(Res.string.web_test_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(Res.string.web_test_body))
            } else {
                // v0.7: one card per (minute, person), the label always first (DECIDED 2/6).
                Text(
                    pluralStringResource(WebRes.plurals.web_notif_person_title, slot.count, slot.count, time, slot.label),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (slot.refused) Text(stringResource(WebRes.string.web_take_refused), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                slot.names.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                if (slot.catchUp) Text(stringResource(Res.string.computer_catch_up, time), style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { services.engine.takeAll(slot) }) {
                    Text(
                        when {
                            slot.test -> stringResource(Res.string.web_first_run_ok)
                            slot.single -> stringResource(Res.string.action_take_all)
                            else -> stringResource(WebRes.string.web_take_all_person, slot.label)
                        },
                    )
                }
                if (!slot.test) OutlinedButton(onClick = { services.engine.snooze(slot) }) {
                    Text(stringResource(Res.string.web_snooze_n, snoozeMin))
                }
            }
        }
    }
}

@Composable
private fun BackupNudge(services: WebServices) {
    var due by remember { mutableStateOf(false) }
    LaunchedEffect(services) {
        due = WebPrefs.backupNudgeDue(services.clock.now().toEpochMilliseconds()) &&
            runCatching { services.db.medications().all().isNotEmpty() }.getOrDefault(false)
    }
    if (!due) return
    val scope = rememberCoroutineScope()
    val save = rememberSaveFile("application/json") { target ->
        if (target != null) scope.launch {
            runCatching {
                val json = withContext(Dispatchers.Default) {
                    Backup.encode(Backup.from(services.db, services.clock.now().toEpochMilliseconds()))
                }
                target.write(json.encodeToByteArray())
                due = false
            }.onFailure { logError("nudge_export_failed", it) }
        }
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.web_backup_nudge))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { save.launch("dosis-backup-${services.clock.todayIn(services.zone)}.json") }) {
                    Text(stringResource(Res.string.web_backup_export))
                }
                TextButton(onClick = {
                    WebPrefs.nudgeLaterAt = services.clock.now().toEpochMilliseconds()
                    due = false
                }) { Text(stringResource(Res.string.web_later)) }
            }
        }
    }
}

/** Must be acknowledged before using the app: where the data lives, how reminders work, no app lock. */
@Composable
private fun FirstRunDialog(onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(Res.string.web_first_run_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.web_first_run_data))
                Text(stringResource(Res.string.web_reminders_honesty))
                Text(stringResource(Res.string.web_no_app_lock))
            }
        },
        confirmButton = { Button(onClick = onOk) { Text(stringResource(Res.string.web_first_run_ok)) } },
    )
}

private fun Typography.withFamily(f: FontFamily) = Typography(
    displayLarge = displayLarge.copy(fontFamily = f),
    displayMedium = displayMedium.copy(fontFamily = f),
    displaySmall = displaySmall.copy(fontFamily = f),
    headlineLarge = headlineLarge.copy(fontFamily = f),
    headlineMedium = headlineMedium.copy(fontFamily = f),
    headlineSmall = headlineSmall.copy(fontFamily = f),
    titleLarge = titleLarge.copy(fontFamily = f),
    titleMedium = titleMedium.copy(fontFamily = f),
    titleSmall = titleSmall.copy(fontFamily = f),
    bodyLarge = bodyLarge.copy(fontFamily = f),
    bodyMedium = bodyMedium.copy(fontFamily = f),
    bodySmall = bodySmall.copy(fontFamily = f),
    labelLarge = labelLarge.copy(fontFamily = f),
    labelMedium = labelMedium.copy(fontFamily = f),
    labelSmall = labelSmall.copy(fontFamily = f),
)

private fun markFirstFrame(): Unit = js("(() => { try { performance.mark('dosis-first-frame'); } catch (e) {} })()")
