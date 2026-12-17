package com.hazzatur.dosis.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.PlatformBackHandler
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.DeletePersonResult
import com.hazzatur.dosis.shared.repo.PersonUsage
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.PersonBadge
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.personName
import com.hazzatur.dosis.ui.common.rememberPeopleView
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.delete
import com.hazzatur.dosis.ui.res.ed_close
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.people_add
import com.hazzatur.dosis.ui.res.people_delete
import com.hazzatur.dosis.ui.res.people_delete_blocked_body
import com.hazzatur.dosis.ui.res.people_delete_blocked_title
import com.hazzatur.dosis.ui.res.people_delete_body
import com.hazzatur.dosis.ui.res.people_delete_title
import com.hazzatur.dosis.ui.res.people_meds_count
import com.hazzatur.dosis.ui.res.people_not_ringing_here
import com.hazzatur.dosis.ui.res.people_rings_here
import com.hazzatur.dosis.ui.res.people_show_meds
import com.hazzatur.dosis.ui.res.people_title
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One row of the People list. [ringsHere] null = sync not connected (no ring status shown). */
internal data class PersonRow(val person: PersonEntity, val usage: PersonUsage, val ringsHere: Boolean?)

/** Reads the People list: visible people with their usage and, while sync is connected, this device's ring choice. */
internal suspend fun AppServices.peopleRows(settings: AppSettings): List<PersonRow> {
    val visible = repo.visiblePeople()
    val connected = runCatching { sync?.isConnected() }.getOrNull() == true
    val scope = RingScope(connected, settings.remindersOnThisDevice, settings.ringMutedPeople, repo.livePersonIds())
    return visible.map { PersonRow(it, repo.personUsage(it.id), if (connected) scope.ringsFor(it.id) else null) }
}

private sealed interface PeopleDialog {
    data object Add : PeopleDialog
    data class Edit(val person: PersonEntity) : PeopleDialog
    data class ConfirmDelete(val person: PersonEntity) : PeopleDialog
    data class Blocked(val person: PersonEntity) : PeopleDialog
}

/**
 * Settings → People (plan §6, UX 2.5): list (badge, name, medicine count, ring status when connected); add with the
 * gates of [AddPersonFlow]; edit name / label / colour; delete only when nothing points at the person (the default
 * person never), else explain and offer "Show their medicines".
 * @param startAdding open the add flow at once (Settings' "Add person" shortcut).
 * @param onShowMeds open Meds filtered to that person.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(
    contentPadding: PaddingValues,
    onClose: () -> Unit,
    onShowMeds: (personId: String) -> Unit,
    startAdding: Boolean = false,
) {
    val s = LocalServices.current
    val scope = rememberCoroutineScope()
    val view = rememberPeopleView()
    val settings by s.settings.flow.collectAsState(initial = AppSettings())
    var refresh by remember { mutableStateOf(0) }
    val rows by produceState<List<PersonRow>?>(null, view, settings, refresh) {
        value = runCatching { s.peopleRows(settings) }.getOrNull() ?: emptyList()
    }
    var dialog by remember { mutableStateOf<PeopleDialog?>(if (startAdding) PeopleDialog.Add else null) }
    PlatformBackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding())) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = { IconButton(onClick = onClose) { Icon(DosisIcons.Filled.Close, stringResource(Res.string.ed_close)) } },
            title = { Text(stringResource(Res.string.people_title), maxLines = 1) },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(rows.orEmpty(), key = { it.person.id }) { row ->
                PersonCard(row, view.live, onClick = { dialog = PeopleDialog.Edit(row.person) })
            }
            item {
                FilledTonalButton(onClick = { dialog = PeopleDialog.Add }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(DosisIcons.Filled.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.people_add))
                }
            }
        }
    }

    when (val d = dialog) {
        null -> {}
        PeopleDialog.Add -> AddPersonFlow { dialog = null; refresh++ }
        is PeopleDialog.Edit -> {
            val p = d.person
            PersonFormDialog(
                existing = p, everyone = view.everyone,
                title = personName(p, view.live),
                onDismiss = { dialog = null },
                onSave = { input ->
                    dialog = null
                    scope.launch {
                        runCatching {
                            withContext(NonCancellable) {
                                // Re-read: a sync may have changed it while the form was open; only the form's fields change.
                                val cur = s.repo.person(p.id) ?: p
                                s.repo.savePerson(cur.copy(name = input.name, label = input.label, colorArgb = input.colorArgb))
                            }
                        }
                        refresh++
                    }
                },
                extra = {
                    if (p.id != PersonEntity.DEFAULT_ID) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val usage = runCatching { s.repo.personUsage(p.id) }.getOrNull()
                                    dialog = if (usage?.isEmpty == true) PeopleDialog.ConfirmDelete(p) else PeopleDialog.Blocked(p)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(Res.string.people_delete), color = MaterialTheme.colorScheme.error) }
                    }
                },
            )
        }
        is PeopleDialog.ConfirmDelete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(Res.string.people_delete_title, personName(d.person, view.live))) },
            text = { Text(stringResource(Res.string.people_delete_body)) },
            confirmButton = {
                DestructiveButton(stringResource(Res.string.delete)) {
                    dialog = null
                    scope.launch {
                        val r = runCatching { withContext(NonCancellable) { s.repo.deletePerson(d.person.id) } }.getOrNull()
                        // Something was added for this person meanwhile: explain instead.
                        if (r is DeletePersonResult.InUse) dialog = PeopleDialog.Blocked(d.person)
                        refresh++
                    }
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.cancel)) } },
        )
        is PeopleDialog.Blocked -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(Res.string.people_delete_blocked_title, personName(d.person, view.live))) },
            text = { Text(stringResource(Res.string.people_delete_blocked_body)) },
            confirmButton = {
                TextButton(onClick = { dialog = null; onShowMeds(d.person.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(Res.string.people_show_meds))
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.ok)) } },
        )
    }
}

@Composable
private fun PersonCard(row: PersonRow, people: List<PersonEntity>, onClick: () -> Unit) {
    DosisCard(Modifier.clip(CardDefaults.shape).clickable(role = Role.Button, onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PersonBadge(row.person, people, Modifier.clearAndSetSemantics { }, showText = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(personName(row.person, people), style = MaterialTheme.typography.titleMedium)
                val n = row.usage.medications
                val parts = listOfNotNull(
                    pluralStringResource(Res.plurals.people_meds_count, n, n),
                    row.ringsHere?.let { stringResource(if (it) Res.string.people_rings_here else Res.string.people_not_ringing_here) },
                )
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The People section inside Settings (rendered through the AfterAppearance slot by DosisRoot): the visible people as
 * badges + names (tap = open People) and an "Add person" shortcut.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleSettingsSection(onOpen: () -> Unit, onAdd: () -> Unit) {
    val view = rememberPeopleView()
    val title = stringResource(Res.string.people_title)
    SectionTitle(title)
    DosisCard(Modifier.clip(CardDefaults.shape).clickable(role = Role.Button, onClickLabel = title, onClick = onOpen)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            view.visible.forEach { p ->
                Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                    PersonBadge(p, view.live, Modifier.clearAndSetSemantics { }, showText = false)
                    Spacer(Modifier.width(6.dp))
                    Text(personName(p, view.live), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        TextButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.people_add)) }
    }
}
