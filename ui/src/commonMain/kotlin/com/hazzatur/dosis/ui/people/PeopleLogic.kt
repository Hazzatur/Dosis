package com.hazzatur.dosis.ui.people

import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.shared.repo.PersonUsage
import kotlin.math.pow

/*
 * v0.7 people rules the UI enforces (plan-final §6, DECIDED 7/11, RT C2/H7). Pure, unit-tested in PeopleLogicTest.
 * Nothing here logs: names are user data.
 */

/**
 * The one-time "Who are these medicines for?" prompt (plan §6). ALL must hold:
 *  - [promptDone] is false (the v0.7 setup wizard and desktop/web first run set it, so fresh installs never see it);
 *  - the default person's name is blank;
 *  - the default person owns ≥ 1 live medication;
 *  - sync not configured, or configured and the v0.7 full re-pull is done (the name may arrive with it: RT C2/C3);
 *  - nothing is ringing (never over the alarm). "After lock + wizard" holds because DosisRoot is composed only then.
 */
data class NamePromptInputs(
    val promptDone: Boolean,
    val defaultName: String,
    val defaultLiveMeds: Int,
    val syncConfigured: Boolean,
    val fullPullDone: Boolean,
    val ringing: Boolean,
)

object NamePromptRule {
    fun shouldShow(i: NamePromptInputs): Boolean =
        !i.promptDone && i.defaultName.isBlank() && i.defaultLiveMeds > 0 &&
            (!i.syncConfigured || i.fullPullDone) && !i.ringing

    /** On synced devices the prompt lists the first 3 medicine names, so the reader can tell whose they are. */
    fun sampleMeds(meds: List<MedicationEntity>, syncConfigured: Boolean): List<String> =
        if (!syncConfigured) emptyList()
        else meds.filter { it.personId == PersonEntity.DEFAULT_ID && !it.deleted }.map { it.name }.take(3)
}

/** The steps before the "Add person" form (plan §6), in order. */
enum class AddPersonStep {
    /** (a) The default person is blank and owns rows: name it first (`name_required_first`, DECIDED 7). */
    NAME_DEFAULT_FIRST,

    /** (b) Sync configured: the server must know people (≥ 0.7.0 or a person record accepted, §4.6 / RT H7). */
    SERVER_CHECK,

    /** (c) Sync configured and this is the 1 → 2 transition: `people_update_first_*` (DECIDED 11). */
    UPDATE_FIRST_WARNING,

    /** The add form itself. */
    FORM,
}

object AddPersonGates {
    /**
     * @param visibleCount people the People screen shows (`repo.visiblePeople()`): a blank default that owns nothing is
     * hidden once someone else exists, so "1" means adding makes the second real person.
     */
    fun steps(defaultName: String, defaultUsage: PersonUsage, syncConfigured: Boolean, visibleCount: Int): List<AddPersonStep> = buildList {
        if (defaultName.isBlank() && !defaultUsage.isEmpty) add(AddPersonStep.NAME_DEFAULT_FIRST)
        if (syncConfigured) {
            add(AddPersonStep.SERVER_CHECK)
            if (visibleCount <= 1) add(AddPersonStep.UPDATE_FIRST_WARNING)
        }
        add(AddPersonStep.FORM)
    }
}

/** What the person form reports (plan §2: names required + unique, labels required ≤ 12 + unique; similar = warn). */
data class PersonFormCheck(
    val nameError: NameError?,
    val labelError: PersonRules.LabelError?,
    /** The label that will be saved: the typed one, or the suggestion while the field is blank. */
    val label: String,
    val similarWarning: Boolean,
) {
    enum class NameError { REQUIRED, TAKEN }

    val ok: Boolean get() = nameError == null && labelError == null
}

object PersonForm {
    /**
     * @param people every person including tombstones (deleted people keep their labels, so those stay taken).
     * @param selfId the edited person, or null for a new one.
     */
    fun check(name: String, label: String, people: List<PersonEntity>, selfId: String?): PersonFormCheck {
        val n = name.trim()
        val nameError = when {
            n.isEmpty() -> PersonFormCheck.NameError.REQUIRED
            PersonRules.nameTaken(n, people, selfId) -> PersonFormCheck.NameError.TAKEN
            else -> null
        }
        val effective = label.trim().ifEmpty { PersonRules.suggestLabel(n, people, selfId) }.take(PersonRules.MAX_LABEL)
        // A blank name leaves the label blank too: report the name only.
        val labelError = if (n.isEmpty() && label.isBlank()) null else PersonRules.labelError(effective, people, selfId)
        return PersonFormCheck(nameError, labelError, effective, nameError == null && PersonRules.nameSimilar(n, people, selfId))
    }
}

/** People colours (UX 2.5: Okabe–Ito minus the status greens/vermillion); names in `people_color_names`. */
val PersonPalette: List<Long> = listOf(
    0xFF0072B2L, // blue
    0xFFE69F00L, // orange
    0xFF56B4E9L, // sky blue
    0xFFCC79A7L, // pink
    0xFF7B5EA7L, // violet
    0xFF8C6D46L, // brown
    0xFF5B6770L, // slate
    0xFFB58A00L, // gold
)

/** New people get the first colour nobody uses (else the first). */
fun firstUnusedPersonColor(people: List<PersonEntity>): Long {
    val used = people.filter { !it.deleted }.mapNotNull { it.colorArgb }.toSet()
    return PersonPalette.firstOrNull { it !in used } ?: PersonPalette.first()
}

/** WCAG 2 contrast helpers for the badge text (≥ 4.5:1, plan §6). */
object BadgeContrast {
    const val BLACK = 0xFF000000L
    const val WHITE = 0xFFFFFFFFL

    fun luminance(argb: Long): Double {
        fun ch(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    fun ratio(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** Black or white, whichever contrasts more with [background]. */
    fun textOn(background: Long): Long = if (ratio(background, BLACK) >= ratio(background, WHITE)) BLACK else WHITE
}

/**
 * The people the People screen and the filters show: live people in display order, minus a blank default person that
 * owns no medication while someone else exists (the virtual default stays out of the way, plan §2). [ownsRows] lets
 * callers that know more than medications (People screen: `repo.visiblePeople()`) use the exact rule.
 */
fun visiblePeopleOf(people: List<PersonEntity>, meds: List<MedicationEntity>): List<PersonEntity> {
    val live = PersonLabel.ordered(people.filter { !it.deleted })
    if (live.size < 2) return live
    val def = live.firstOrNull { it.id == PersonEntity.DEFAULT_ID } ?: return live
    val owns = meds.any { !it.deleted && it.personId == PersonEntity.DEFAULT_ID }
    return if (def.name.isBlank() && !owns) live - def else live
}

/** Group names of one person's live medications, in display order (same rule as `repo.groups`). */
fun groupsOf(personId: String, meds: List<MedicationEntity>): List<String> =
    meds.filter { !it.deleted && it.personId == personId && it.groupName.isNotBlank() }
        .map { it.groupName.trim() }.distinctBy { PersonRules.fold(it) }.sortedBy { PersonRules.fold(it) }

/** The filter row shows with 2+ people, or when someone has groups (plan §6: hidden with one person and no groups). */
fun filterRowVisible(visible: List<PersonEntity>, meds: List<MedicationEntity>): Boolean =
    visible.size >= 2 || visible.any { groupsOf(it.id, meds).isNotEmpty() }
