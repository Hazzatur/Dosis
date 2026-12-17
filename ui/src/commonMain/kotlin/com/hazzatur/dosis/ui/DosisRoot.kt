package com.hazzatur.dosis.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.platform.rememberOpenFile
import com.hazzatur.dosis.platform.rememberSaveFile
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.ImportResult
import com.hazzatur.dosis.ui.calendar.CalendarScreen
import com.hazzatur.dosis.ui.common.PersonPicker
import com.hazzatur.dosis.ui.common.personNameText
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.meds.MedsScreen
import com.hazzatur.dosis.ui.people.AddPersonFlow
import com.hazzatur.dosis.ui.people.NamePromptHost
import com.hazzatur.dosis.ui.people.PeopleScreen
import com.hazzatur.dosis.ui.people.PeopleSettingsSection
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.exported
import com.hazzatur.dosis.ui.res.import_failed
import com.hazzatur.dosis.ui.res.import_already_same
import com.hazzatur.dosis.ui.res.import_confirm
import com.hazzatur.dosis.ui.res.import_new_person
import com.hazzatur.dosis.ui.res.import_same_file_other
import com.hazzatur.dosis.ui.res.import_whose
import com.hazzatur.dosis.ui.res.imported
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.tab_calendar
import com.hazzatur.dosis.ui.res.tab_meds
import com.hazzatur.dosis.ui.res.tab_settings
import com.hazzatur.dosis.ui.res.tab_today
import com.hazzatur.dosis.ui.res.tab_vitals
import com.hazzatur.dosis.ui.settings.SettingsScreen
import com.hazzatur.dosis.ui.today.TodayScreen
import com.hazzatur.dosis.ui.vitals.VitalsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

enum class DosisTab(val label: StringResource, val icon: ImageVector) {
    TODAY(Res.string.tab_today, DosisIcons.Filled.Today),
    CALENDAR(Res.string.tab_calendar, DosisIcons.Filled.CalendarMonth),
    MEDS(Res.string.tab_meds, DosisIcons.Filled.Medication),
    VITALS(Res.string.tab_vitals, DosisIcons.Filled.MonitorHeart),
    SETTINGS(Res.string.tab_settings, DosisIcons.Filled.Settings),
}

/** Largest prescription or backup file the import reads (a year of doses is well under 1 MB). */
private const val MAX_IMPORT_BYTES = 20L * 1024 * 1024

/**
 * The app on every platform: bottom tabs, snackbar, prescription import and backup export. The host wraps it in
 * `DosisTheme` and provides `LocalServices` / `LocalSettingsSlots`; platform gates (Android's app lock and setup
 * wizard, the desktop/web first-run sheet) stay with the host, around this.
 *
 * [bundledSeed]: a prescription bundled into a private debug build (Android only; never on desktop/web).
 */
@Composable
fun DosisRoot(
    settings: AppSettings,
    bundledSeed: String? = null,
    onRunSetup: () -> Unit = {},
) {
    val services = LocalServices.current
    var tab by rememberSaveable { mutableStateOf(DosisTab.TODAY) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val importedMsg = stringResource(Res.string.imported)
    val importFailedMsg = stringResource(Res.string.import_failed)
    val exportedMsg = stringResource(Res.string.exported)

    // People (v0.7): Settings → People opens over the Settings tab; the naming prompt runs on top of everything.
    var peopleOpen by rememberSaveable { mutableStateOf(false) }
    var peopleAdding by rememberSaveable { mutableStateOf(false) }
    // Import (v0.7 §3): with 2+ people the file waits here until the user picks whose it is (no preselection, RT H5).
    var importFile by remember { mutableStateOf<PrescriptionFile?>(null) }
    var importInfo by remember { mutableStateOf<String?>(null) }

    suspend fun importInto(file: PrescriptionFile, personId: String) {
        runCatching { withContext(NonCancellable) { services.repo.importPrescriptionInto(file, personId) } }
            .onSuccess { r ->
                when (r.outcome) {
                    ImportResult.Outcome.NEW -> {
                        tab = DosisTab.TODAY
                        snackbar.showSnackbar(importedMsg)
                    }
                    ImportResult.Outcome.ALREADY_SAME -> importInfo = services.importInfo(r, personId)
                    ImportResult.Outcome.SAME_FILE_OTHER -> {
                        tab = DosisTab.TODAY
                        importInfo = services.importInfo(r, personId)
                    }
                }
            }
            .onFailure { snackbar.showSnackbar(importFailedMsg + ": " + (it.message ?: it::class.simpleName)) }
    }

    // Same flow and messages as v0.4's MainActivity: parse off the main thread, import, jump to Today.
    // The failure text is shown on screen only (never logged: parser messages can quote the file).
    fun importText(text: String) = scope.launch {
        runCatching { withContext(Dispatchers.Default) { PrescriptionFile.parse(text) } }
            .onSuccess { file ->
                val visible = runCatching { services.repo.visiblePeople() }.getOrDefault(emptyList())
                if (visible.size >= 2) importFile = file
                else importInto(file, visible.firstOrNull()?.id ?: PersonEntity.DEFAULT_ID)
            }
            .onFailure { snackbar.showSnackbar(importFailedMsg + ": " + (it.message ?: it::class.simpleName)) }
    }

    val openDoc = rememberOpenFile(listOf("application/json", "text/plain", "*/*")) { picked ->
        if (picked != null) scope.launch {
            runCatching { picked.read(MAX_IMPORT_BYTES).decodeToString() }
                .onSuccess { importText(it) }
                .onFailure { snackbar.showSnackbar(importFailedMsg + ": " + (it.message ?: it::class.simpleName)) }
        }
    }
    val saveDoc = rememberSaveFile("application/json") { target ->
        if (target != null) scope.launch {
            val json = withContext(Dispatchers.Default) {
                Backup.encode(Backup.from(services.db, services.clock.now().toEpochMilliseconds()))
            }
            target.write(json.encodeToByteArray())
            snackbar.showSnackbar(exportedMsg)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                DosisTab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(stringResource(t.label), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        val onImport = { openDoc.launch() }
        when (tab) {
            DosisTab.TODAY -> TodayScreen(snackbar, padding, onImport = {
                if (bundledSeed != null) importText(bundledSeed) else onImport()
            })
            DosisTab.CALENDAR -> CalendarScreen(padding)
            DosisTab.MEDS -> MedsScreen(padding, snackbar)
            DosisTab.VITALS -> VitalsScreen(padding, settings)
            DosisTab.SETTINGS -> if (peopleOpen) {
                PeopleScreen(
                    contentPadding = padding,
                    onClose = { peopleOpen = false; peopleAdding = false },
                    onShowMeds = { id ->
                        scope.launch { runCatching { services.settings.setViewFilter(ViewFilter.Person(id).encode()) } }
                        peopleOpen = false
                        peopleAdding = false
                        tab = DosisTab.MEDS
                    },
                    startAdding = peopleAdding,
                )
            } else {
                val base = LocalSettingsSlots.current
                val slots = remember(base) {
                    PeopleSettingsSlots(base, onOpen = { peopleAdding = false; peopleOpen = true }, onAdd = { peopleAdding = true; peopleOpen = true })
                }
                CompositionLocalProvider(LocalSettingsSlots provides slots) {
                    SettingsScreen(
                        contentPadding = padding,
                        onImport = onImport,
                        onLoadBundled = bundledSeed?.let { s -> { importText(s); Unit } },
                        onExport = { saveDoc.launch("dosis-backup-${services.clock.todayIn(services.zone)}.json") },
                        onRunSetup = onRunSetup,
                    )
                }
            }
        }
    }

    importFile?.let { file ->
        ImportWhoseDialog(
            onDismiss = { importFile = null },
            onImport = { personId ->
                importFile = null
                scope.launch { importInto(file, personId) }
            },
        )
    }
    importInfo?.let { text ->
        AlertDialog(
            onDismissRequest = { importInfo = null },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { importInfo = null }) { Text(stringResource(Res.string.ok)) } },
        )
    }
    // After lock + wizard (the hosts compose DosisRoot only then); never while a reminder rings (checked inside).
    NamePromptHost(settings)
}

/** The info line after an import that wrote nothing or added a separate course (plan §3, RT 3b). Names, never labels. */
private suspend fun AppServices.importInfo(r: ImportResult, personId: String): String {
    val people = repo.everyone()
    val target = personNameText(repo.person(personId), people)
    return when (r.outcome) {
        ImportResult.Outcome.SAME_FILE_OTHER -> {
            val others = r.otherPeople.map { personNameText(repo.person(it), people) }.joinToString(", ")
            getString(Res.string.import_same_file_other, others, target)
        }
        else -> getString(Res.string.import_already_same, target)
    }
}

/**
 * "Whose prescription is this?" (plan §3): people chips without preselection plus "New person…" (the add flow with
 * its gates); Import stays disabled until someone is chosen.
 */
@Composable
private fun ImportWhoseDialog(onDismiss: () -> Unit, onImport: (personId: String) -> Unit) {
    val services = LocalServices.current
    var chosen by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var people by remember { mutableStateOf<List<PersonEntity>>(emptyList()) }
    LaunchedEffect(refresh) { people = runCatching { services.repo.visiblePeople() }.getOrDefault(emptyList()) }
    if (adding) {
        AddPersonFlow { p ->
            adding = false
            if (p != null) chosen = p.id
            refresh++
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.import_whose)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PersonPicker(
                    selectedId = chosen ?: "", people = people, onSelect = { chosen = it },
                    extra = {
                        FilterChip(
                            selected = false, onClick = { adding = true },
                            label = { Text(stringResource(Res.string.import_new_person)) },
                            leadingIcon = { Icon(DosisIcons.Filled.Add, null) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { chosen?.let(onImport) }, enabled = chosen != null, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.import_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.cancel)) } },
    )
}

/**
 * The host's settings slots plus the People section after Appearance. Delegation (`by base`) forwards every other
 * slot, including ones added later, unchanged.
 */
private class PeopleSettingsSlots(
    private val base: SettingsSlots,
    private val onOpen: () -> Unit,
    private val onAdd: () -> Unit,
) : SettingsSlots by base {
    @Composable
    override fun AfterAppearance() {
        PeopleSettingsSection(onOpen = onOpen, onAdd = onAdd)
        base.AfterAppearance()
    }
}
