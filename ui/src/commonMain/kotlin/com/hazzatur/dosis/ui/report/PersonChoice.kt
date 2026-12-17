package com.hazzatur.dosis.ui.report

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.common.PersonPicker
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.person_numbered_fallback
import org.jetbrains.compose.resources.stringResource

/**
 * Who a per-person screen (vitals, doctor report, CSV, care plan, v1 restore) can choose (plan v0.7 §3, §6;
 * DECIDED 4: one person at a time, never mixed). Pure; the screens use [rememberPeople] for the data.
 */
object PersonChoice {
    /** Selection value for rows whose person isn't known on this device (shown as "?"). Never a real person id. */
    const val UNKNOWN = "\u0000unknown"

    /**
     * The people to offer: the visible people, plus deleted people that still own some of [owners] (they keep their
     * name/label), in display order.
     */
    fun choices(visible: List<PersonEntity>, everyone: List<PersonEntity>, owners: Collection<String> = emptyList()): List<PersonEntity> {
        val ids = visible.mapTo(HashSet()) { it.id }
        val owned = owners.toSet()
        val extra = everyone.filter { it.id !in ids && it.id in owned }
        return PersonLabel.ordered(visible + extra)
    }

    /** True when some of [owners] is no known person here (not even a deleted one). */
    fun hasUnknown(everyone: List<PersonEntity>, owners: Collection<String>): Boolean {
        val known = everyone.mapTo(HashSet()) { it.id }
        return owners.any { it !in known }
    }

    /** Whether [personId] (a row's person) belongs to the [selected] choice. */
    fun matches(personId: String, selected: String?, everyone: List<PersonEntity>): Boolean = when (selected) {
        null -> false
        UNKNOWN -> everyone.none { it.id == personId }
        else -> personId == selected
    }

    /**
     * Single-item screens (vitals, care plan; RT H5 allows a default there because the title names the person):
     * [current] if still a choice, else the view filter's person if it is one, else the first choice.
     */
    fun initial(choices: List<PersonEntity>, current: String?, filterPersonId: String?, unknownOffered: Boolean = false): String? {
        val ids = choices.map { it.id }
        return when {
            current != null && (current in ids || (current == UNKNOWN && unknownOffered)) -> current
            filterPersonId != null && filterPersonId in ids -> filterPersonId
            else -> ids.firstOrNull()
        }
    }

    /**
     * Bulk actions (report, CSV, v1 restore; plan §0.7, RT H5): no preselection with 2+ people. The only choice when
     * there is one; [current] when it is still a choice; else null (the action stays disabled).
     */
    fun bulk(choices: List<PersonEntity>, current: String?): String? = when {
        current != null && choices.any { it.id == current } -> current
        choices.size == 1 -> choices[0].id
        else -> null
    }

    /** The person's full name for documents (never the label), or the numbered fallback; "?" for an unknown id. */
    fun name(personId: String?, everyone: List<PersonEntity>, numbered: (Int) -> String): String =
        PersonLabel.name(everyone.firstOrNull { it.id == personId }, everyone, numbered)

    /** The short label (badge text) for a title such as "New reading · Uno"; "?" for an unknown id. */
    fun label(personId: String?, everyone: List<PersonEntity>, numbered: (Int) -> String): String =
        PersonLabel.display(everyone.firstOrNull { it.id == personId }, everyone, numbered)
}

/** The household as one screen sees it: [visible] people (People list rules) and [everyone] (tombstones too, for labels). */
class PeopleNow(val visible: List<PersonEntity>, val everyone: List<PersonEntity>) {
    /** More than one person to choose from: the person pickers show (with one person the screens look like v0.6). */
    val several: Boolean get() = visible.size > 1
}

/** Live [PeopleNow]; null until first read. Never logs or throws (a failed read keeps the last value). */
@Composable
fun rememberPeople(): PeopleNow? {
    val g = LocalServices.current
    val live by remember(g) { g.repo.observePeople() }.collectAsState(initial = null)
    val all by remember(g) { g.repo.observeEveryone() }.collectAsState(initial = null)
    var now by remember { mutableStateOf<PeopleNow?>(null) }
    LaunchedEffect(live, all) {
        val everyone = all ?: return@LaunchedEffect
        if (live == null) return@LaunchedEffect
        runCatching { g.repo.visiblePeople() }.onSuccess { now = PeopleNow(it, everyone) }
    }
    return now
}

/** "Person 1" / "Persona 1": the numbered fallback for a person without a name or label (never "Me"). */
@Composable
fun numberedPerson(): (Int) -> String {
    val template = stringResource(Res.string.person_numbered_fallback, "\u0001")
    return remember(template) { { n: Int -> template.replace("\u0001", n.toString()) } }
}

/**
 * The person picker these screens use: U1's [PersonPicker] (fixed signature). Tests provide a simple chip row here,
 * so they don't depend on how the shared picker draws its chips.
 */
internal val LocalPersonPicker = staticCompositionLocalOf<@Composable (String, List<PersonEntity>, (String) -> Unit, Modifier) -> Unit> {
    { selected, people, onSelect, modifier -> PersonPicker(selected, people, onSelect, modifier) }
}

/** [PersonPicker] (or the test's stand-in); [selected] null = nothing chosen yet. */
@Composable
internal fun ChoosePerson(selected: String?, people: List<PersonEntity>, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LocalPersonPicker.current(selected ?: "", people, onSelect, modifier)
}
