package com.hazzatur.dosis.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.people.BadgeContrast
import com.hazzatur.dosis.ui.people.filterRowVisible
import com.hazzatur.dosis.ui.people.visiblePeopleOf
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.filter_all_groups
import com.hazzatur.dosis.ui.res.filter_everyone
import com.hazzatur.dosis.ui.res.filter_hint_once
import com.hazzatur.dosis.ui.res.filter_row_desc
import com.hazzatur.dosis.ui.res.person_numbered_fallback
import com.hazzatur.dosis.ui.res.person_unknown_hint
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import com.hazzatur.dosis.ui.people.groupsOf as groupsOfMeds

/*
 * v0.7 people widgets (plan-final §6, UX 1.3/1.4/2.4/§3). Owner: U1. The signatures of PersonBadge, PersonFilterChips
 * and PersonPicker are a contract for every wave-1 package (additive optional parameters only).
 *
 * Label grammar (UX 1.3): a label is a tag ("Uno · Testamol"), never a verb subject or "de %1$s".
 * Identity is shape + text, never colour alone. Names and labels are user data: never logged.
 */

// ---------------- texts ----------------

/**
 * The short tag shown on every dose surface: label → name's first word → "Person 1" / "Persona 1" (never "Me"/"Yo").
 * Null person (unknown on this device) = "?".
 */
@Composable
fun personDisplay(person: PersonEntity?, people: List<PersonEntity>): String {
    if (person == null) return PersonLabel.UNKNOWN
    val fallback = stringResource(Res.string.person_numbered_fallback, PersonLabel.number(person, people))
    return PersonLabel.display(person, people) { fallback }
}

/** The full name ("Persona Uno"), or the numbered fallback while blank. Used for TalkBack and sentences. */
@Composable
fun personName(person: PersonEntity?, people: List<PersonEntity>): String {
    if (person == null) return PersonLabel.UNKNOWN
    val fallback = stringResource(Res.string.person_numbered_fallback, PersonLabel.number(person, people))
    return PersonLabel.name(person, people) { fallback }
}

/** [personDisplay] outside composition (snackbars, dialogs built in coroutines). */
suspend fun personDisplayText(person: PersonEntity?, people: List<PersonEntity>): String {
    if (person == null) return PersonLabel.UNKNOWN
    val fallback = getString(Res.string.person_numbered_fallback, PersonLabel.number(person, people))
    return PersonLabel.display(person, people) { fallback }
}

/** [personName] outside composition. */
suspend fun personNameText(person: PersonEntity?, people: List<PersonEntity>): String {
    if (person == null) return PersonLabel.UNKNOWN
    val fallback = getString(Res.string.person_numbered_fallback, PersonLabel.number(person, people))
    return PersonLabel.name(person, people) { fallback }
}

// ---------------- people state ----------------

/**
 * What list screens need about people, from live flows: [everyone] (tombstones included, for labels of rows that still
 * point at a deleted person), [live] people in display order, [visible] (minus an empty blank default once someone
 * else exists) and the medications the groups come from.
 */
data class PeopleView(
    val everyone: List<PersonEntity>,
    val meds: List<MedicationEntity>,
) {
    val live: List<PersonEntity> = PersonLabel.ordered(everyone.filter { !it.deleted })
    val visible: List<PersonEntity> = visiblePeopleOf(everyone, meds)

    /** 2+ people: badges, person headers and per-person wording appear. With one person the app looks like v0.6. */
    val multiple: Boolean get() = visible.size >= 2

    /** Plan §6: the filter row is hidden with one person and no groups. */
    val showFilterRow: Boolean get() = filterRowVisible(visible, meds)

    fun person(id: String?): PersonEntity? = id?.let { i -> everyone.firstOrNull { it.id == i } }
    fun groupsOf(personId: String): List<String> = groupsOfMeds(personId, meds)
}

@Composable
fun rememberPeopleView(): PeopleView {
    val s = LocalServices.current
    val everyone by remember { s.repo.observeEveryone() }.collectAsState(initial = listOf(PersonEntity.DEFAULT))
    val meds by remember { s.db.medications().observeAll() }.collectAsState(initial = emptyList())
    return remember(everyone, meds) { PeopleView(everyone, meds) }
}

// ---------------- widgets ----------------

/**
 * Badge (1–2 chars, rounded square so it never looks like a medicine dot) plus, when [showText], the person's
 * label as text. Text colour black or white, whichever contrasts more (≥ 4.5:1 on the people palette). TalkBack reads
 * the person's NAME (never the label: "U" is useless); an unknown person reads `person_unknown_hint`.
 * @param people every known person in display order (for the numbered fallback "Person 1").
 */
@Composable
fun PersonBadge(
    person: PersonEntity?,
    people: List<PersonEntity>,
    modifier: Modifier = Modifier,
    showText: Boolean = true,
) {
    val display = personDisplay(person, people)
    val unknownHint = stringResource(Res.string.person_unknown_hint)
    val spoken = if (person == null) unknownHint else personName(person, people)
    val argb = person?.colorArgb
    val container = argb?.let { Color(it.toInt()) } ?: MaterialTheme.colorScheme.secondaryContainer
    val content = argb?.let { Color(BadgeContrast.textOn(it).toInt()) } ?: MaterialTheme.colorScheme.onSecondaryContainer
    Row(modifier.clearAndSetSemantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                .background(container, RoundedCornerShape(6.dp))
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(PersonLabel.badge(display), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = content, maxLines = 1)
        }
        if (showText) {
            Spacer(Modifier.width(6.dp))
            // Never ellipsized: labels are ≤ 12 characters and may wrap at large font scales.
            Text(if (person == null) "${PersonLabel.UNKNOWN} · $unknownHint" else display, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Filter row for Today / Meds (/ Calendar): Everyone · each person; a group row only when one person is selected and
 * has groups. Callers hide it with one person and no groups ([PeopleView.showFilterRow]). A VIEW choice only: never
 * read by reminders or Take rules. The first time a person or group is chosen it shows `filter_hint_once` (once per
 * device, `filterHintShown`).
 * @param groupsOf the group names of one person, in display order.
 */
@Composable
fun PersonFilterChips(
    filter: ViewFilter,
    people: List<PersonEntity>,
    groupsOf: (personId: String) -> List<String>,
    onChange: (ViewFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalServices.current
    val scope = rememberCoroutineScope()
    var hint by remember { mutableStateOf(false) }
    val rowDesc = stringResource(Res.string.filter_row_desc)
    fun change(f: ViewFilter) {
        onChange(f)
        if (f != ViewFilter.Everyone) scope.launch {
            runCatching {
                if (!s.settings.current().filterHintShown) {
                    hint = true
                    s.settings.setFilterHintShown()
                }
            }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup().semantics { contentDescription = rowDesc },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = filter == ViewFilter.Everyone, onClick = { change(ViewFilter.Everyone) },
                label = { Text(stringResource(Res.string.filter_everyone)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            people.forEach { p ->
                FilterChip(
                    selected = filter.personIdOrNull == p.id, onClick = { change(ViewFilter.Person(p.id)) },
                    label = { Text(personDisplay(p, people)) },
                    leadingIcon = { PersonBadge(p, people, Modifier.clearAndSetSemantics { }, showText = false) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        val pid = filter.personIdOrNull
        val groups = if (pid != null && people.any { it.id == pid }) groupsOf(pid) else emptyList()
        if (pid != null && groups.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filter is ViewFilter.Person, onClick = { change(ViewFilter.Person(pid)) },
                    label = { Text(stringResource(Res.string.filter_all_groups)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                groups.forEach { g ->
                    FilterChip(
                        selected = (filter as? ViewFilter.Group)?.group == g, onClick = { change(ViewFilter.Group(pid, g)) },
                        label = { Text(g) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
        if (hint) {
            Text(stringResource(Res.string.filter_hint_once), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Picks whose medicine / vitals / report this is ([selectedId] = a person id; "" = nothing chosen yet, as the bulk
 * pickers require with 2+ people, RT H5). Chips show badge + full name.
 * @param extra more chips after the people (e.g. import's "New person…").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonPicker(
    selectedId: String,
    people: List<PersonEntity>,
    onSelect: (personId: String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    extra: (@Composable FlowRowScope.() -> Unit)? = null,
) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        people.forEach { p ->
            FilterChip(
                selected = p.id == selectedId, onClick = { onSelect(p.id) }, enabled = enabled,
                label = { Text(personName(p, people)) },
                leadingIcon = { PersonBadge(p, people, Modifier.clearAndSetSemantics { }, showText = false) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton },
            )
        }
        extra?.invoke(this)
    }
}
