package com.hazzatur.dosis.ui.people

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.ui.common.announceChanges
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.ed_selected
import com.hazzatur.dosis.ui.res.name_prompt_title
import com.hazzatur.dosis.ui.res.name_required_first
import com.hazzatur.dosis.ui.res.ok
import com.hazzatur.dosis.ui.res.people_add
import com.hazzatur.dosis.ui.res.people_color
import com.hazzatur.dosis.ui.res.people_color_names
import com.hazzatur.dosis.ui.res.people_label
import com.hazzatur.dosis.ui.res.people_label_help
import com.hazzatur.dosis.ui.res.people_label_taken
import com.hazzatur.dosis.ui.res.people_name
import com.hazzatur.dosis.ui.res.people_name_hint
import com.hazzatur.dosis.ui.res.people_name_required
import com.hazzatur.dosis.ui.res.people_name_similar
import com.hazzatur.dosis.ui.res.people_name_taken
import com.hazzatur.dosis.ui.res.people_update_first_body
import com.hazzatur.dosis.ui.res.people_update_first_ok
import com.hazzatur.dosis.ui.res.people_update_first_title
import com.hazzatur.dosis.ui.res.save
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/** What the person form saves. */
data class PersonInput(val name: String, val label: String, val colorArgb: Long?)

/**
 * The person form (add / edit / name the default person): Name (required, unique), Short label (suggested from the
 * name until edited, ≤ 12, unique), and optionally Color (8 swatches with TalkBack names and a check icon).
 * @param everyone all people incl. tombstones (their labels stay taken).
 * @param intro paragraphs above the fields (e.g. `name_required_first`, the naming prompt's body).
 * @param extra content under the fields (e.g. the Delete button).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonFormDialog(
    existing: PersonEntity?,
    everyone: List<PersonEntity>,
    title: String,
    onDismiss: () -> Unit,
    onSave: (PersonInput) -> Unit,
    intro: List<String> = emptyList(),
    showColor: Boolean = true,
    dismissText: String = stringResource(Res.string.cancel),
    onDismissButton: () -> Unit = onDismiss,
    extra: @Composable () -> Unit = {},
) {
    val selfId = existing?.id
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var labelEdited by remember { mutableStateOf(existing?.label?.isNotBlank() == true) }
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var color by remember { mutableStateOf(existing?.colorArgb ?: firstUnusedPersonColor(everyone.filter { it.id != selfId })) }
    var showErrors by remember { mutableStateOf(false) }
    val shownLabel = if (labelEdited) label else PersonRules.suggestLabel(name, everyone, selfId)
    val check = PersonForm.check(name, shownLabel, everyone, selfId)

    val nameError = if (!showErrors) null else when (check.nameError) {
        PersonFormCheck.NameError.REQUIRED -> stringResource(Res.string.people_name_required)
        PersonFormCheck.NameError.TAKEN -> stringResource(Res.string.people_name_taken)
        null -> null
    }
    // TAKEN shows at once (the suggestion never is); BLANK can't happen (the suggestion fills it), TOO_LONG is cut.
    val labelError = if (check.labelError == PersonRules.LabelError.TAKEN) stringResource(Res.string.people_label_taken) else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                intro.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.people_name)) },
                    placeholder = { Text(stringResource(Res.string.people_name_hint)) },
                    singleLine = true, isError = nameError != null,
                    supportingText = nameError?.let { { Text(it, Modifier.announceChanges()) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = shownLabel,
                    onValueChange = { labelEdited = true; label = it.take(PersonRules.MAX_LABEL) },
                    label = { Text(stringResource(Res.string.people_label)) },
                    singleLine = true, isError = labelError != null,
                    supportingText = { Text(labelError ?: stringResource(Res.string.people_label_help)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (check.similarWarning) {
                    Text(stringResource(Res.string.people_name_similar), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (showColor) PersonColorSwatches(color) { color = it }
                extra()
            }
        },
        confirmButton = {
            TextButton(onClick = {
                showErrors = true
                if (check.ok) onSave(PersonInput(name.trim(), check.label, color))
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismissButton, modifier = Modifier.heightIn(min = 48.dp)) { Text(dismissText) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonColorSwatches(selected: Long?, onPick: (Long) -> Unit) {
    val names = stringArrayResource(Res.array.people_color_names)
    val selectedDesc = stringResource(Res.string.ed_selected)
    Text(stringResource(Res.string.people_color), style = MaterialTheme.typography.titleSmall)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PersonPalette.forEachIndexed { i, argb ->
            val isSel = selected == argb
            val name = names.getOrElse(i) { "" }
            Box(
                Modifier.size(48.dp)
                    .selectable(selected = isSel, role = Role.RadioButton, onClick = { onPick(argb) })
                    .semantics { contentDescription = name; if (isSel) stateDescription = selectedDesc },
                contentAlignment = Alignment.Center,
            ) {
                // Rounded squares like the person badge; the selected one has a check icon, not only a border.
                Box(
                    Modifier.size(36.dp).background(Color(argb.toInt()), RoundedCornerShape(8.dp))
                        .then(if (isSel) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), RoundedCornerShape(8.dp)) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSel) Icon(DosisIcons.Filled.Check, null, tint = Color(BadgeContrast.textOn(argb).toInt()), modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Facts the "Add person" gates need, read fresh each time the flow starts. */
internal suspend fun AppServices.addPersonSteps(): List<AddPersonStep> {
    val def = repo.person(PersonEntity.DEFAULT_ID) ?: PersonEntity.DEFAULT
    return AddPersonGates.steps(def.name, repo.personUsage(PersonEntity.DEFAULT_ID), syncConfigured(), repo.visiblePeople().size)
}

/**
 * "Add person" with its gates (plan §6, DECIDED 7/11, RT H7), used by the People screen and import's "New person…":
 * (a) name a blank default person that owns rows, (b) sync configured → the server must know people, (c) sync
 * configured and 1 → 2 people → "Update every device first", then the form. [onDone] gets the new person, or null
 * when cancelled / refused.
 */
@Composable
fun AddPersonFlow(onDone: (PersonEntity?) -> Unit) {
    val s = LocalServices.current
    val scope = rememberCoroutineScope()
    var steps by remember { mutableStateOf<List<AddPersonStep>?>(null) }
    var everyone by remember { mutableStateOf<List<PersonEntity>>(emptyList()) }
    var refused by remember { mutableStateOf<AddPersonSupport?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        everyone = s.repo.everyone()
        steps = runCatching { s.addPersonSteps() }.getOrElse { listOf(AddPersonStep.FORM) }
    }
    fun next() { steps = steps?.drop(1) }

    refused?.let { r ->
        AddPersonRefusal(r) { onDone(null) }
        return
    }
    when (steps?.firstOrNull()) {
        null -> {}
        AddPersonStep.NAME_DEFAULT_FIRST -> {
            val def = everyone.firstOrNull { it.id == PersonEntity.DEFAULT_ID } ?: PersonEntity.DEFAULT
            PersonFormDialog(
                existing = def, everyone = everyone,
                title = stringResource(Res.string.name_prompt_title),
                intro = listOf(stringResource(Res.string.name_required_first)),
                showColor = false,
                onDismiss = { onDone(null) },
                onSave = { input ->
                    if (!busy) {
                        busy = true
                        scope.launch {
                            val ok = runCatching { withContext(NonCancellable) { s.nameDefaultPerson(input) } }.isSuccess
                            busy = false
                            if (ok) { everyone = s.repo.everyone(); next() } else onDone(null)
                        }
                    }
                },
            )
        }
        AddPersonStep.SERVER_CHECK -> {
            LaunchedEffect(Unit) {
                when (val r = s.addPersonSupport()) {
                    AddPersonSupport.NO_SYNC, AddPersonSupport.SUPPORTED -> next()
                    else -> refused = r
                }
            }
            AlertDialog(
                onDismissRequest = { onDone(null) },
                title = { Text(stringResource(Res.string.people_add)) },
                text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(Res.string.cancel)) } },
            )
        }
        AddPersonStep.UPDATE_FIRST_WARNING -> AlertDialog(
            onDismissRequest = { onDone(null) },
            title = { Text(stringResource(Res.string.people_update_first_title)) },
            text = { Text(stringResource(Res.string.people_update_first_body)) },
            confirmButton = { TextButton(onClick = ::next, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.people_update_first_ok)) } },
            dismissButton = { TextButton(onClick = { onDone(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(Res.string.cancel)) } },
        )
        AddPersonStep.FORM -> PersonFormDialog(
            existing = null, everyone = everyone,
            title = stringResource(Res.string.people_add),
            onDismiss = { onDone(null) },
            onSave = { input ->
                if (!busy) {
                    busy = true
                    scope.launch {
                        val p = runCatching { withContext(NonCancellable) { s.repo.addPerson(input.name, input.label, input.colorArgb) } }.getOrNull()
                        busy = false
                        onDone(p)
                    }
                }
            },
        )
    }
}

/**
 * Names the default person (naming prompt, gate (a)). A colour is given if it had none. A name that arrived meanwhile
 * (sync) is kept: this only fills a blank default.
 * @return false when the default already had a name (nothing written).
 */
internal suspend fun AppServices.nameDefaultPerson(input: PersonInput): Boolean {
    val def = repo.person(PersonEntity.DEFAULT_ID) ?: PersonEntity.DEFAULT
    if (def.name.isNotBlank()) return false
    val color = input.colorArgb ?: def.colorArgb ?: firstUnusedPersonColor(repo.people().filter { it.id != def.id })
    repo.savePerson(def.copy(name = input.name.trim(), label = input.label.trim(), colorArgb = color))
    return true
}

/** Red, error-coloured confirm button text for destructive actions. */
@Composable
internal fun DestructiveButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick, modifier = Modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) { Text(text) }
}
