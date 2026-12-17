package com.hazzatur.dosis.ui.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.ui.res.Res
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/*
 * v0.7 people on Today / Calendar / the as-needed sheet (plan-final §6, owner U2). Pure rules first, then the texts.
 * Filters only sort and show: nothing here is read by reminders, AlertPlan, the widget or any Take rule.
 * Names and labels are user data: never logged.
 */

/**
 * Who Today / Calendar can show, from live flows. [everyone] = every person incl. tombstones (labels of rows that still
 * point at a deleted person), [meds] = the non-deleted medications.
 */
data class PeopleInfo(
    val everyone: List<PersonEntity> = listOf(PersonEntity.DEFAULT),
    val meds: List<MedicationEntity> = emptyList(),
) {
    /** Live people in display order. */
    val live: List<PersonEntity> = PersonLabel.ordered(everyone.filter { !it.deleted })

    /**
     * [live] minus the default person while it is blank, owns no medication and someone else exists (plan §2; the
     * same rule as `DosisRepository.visiblePeople`, restricted to medications, which is all Today shows).
     */
    val visible: List<PersonEntity> = if (live.size < 2) live else live.filterNot { p ->
        p.id == PersonEntity.DEFAULT_ID && p.name.isBlank() && meds.none { it.personId == PersonEntity.DEFAULT_ID }
    }

    /**
     * 2+ owners (visible people, or a medicine of a person unknown here): badges, person headers and per-person wording
     * appear. With one person the screens look exactly like v0.6.
     */
    val multiple: Boolean = (visible.map { it.id } + meds.map { it.personId }).toSet().size >= 2

    /** Group names of one person, in display order (case-insensitive), blanks excluded. */
    fun groupsOf(personId: String): List<String> =
        meds.filter { it.personId == personId && it.groupName.isNotBlank() }.map { it.groupName.trim() }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    /** Plan §6: the filter row is hidden with one person and no groups. */
    val showFilterRow: Boolean = visible.size >= 2 || visible.any { groupsOf(it.id).isNotEmpty() }

    /** A person by id (tombstones included); null = unknown on this device ("?"). */
    fun person(id: String?): PersonEntity? = id?.let { i -> everyone.firstOrNull { it.id == i } }

    /** Display order of [personId]: visible people first, unknown ids last. */
    fun order(personId: String?): Int = visible.indexOfFirst { it.id == personId }.let { if (it < 0) Int.MAX_VALUE else it }

    /**
     * The filter to apply now. The stored choice is dropped (→ Everyone) when its person / group no longer exists or
     * when no filter row is shown (nothing may stay hidden without a visible way back). Opening from a reminder resets
     * the STORED value in the platform (MainActivity, plan §6), so it arrives here as Everyone.
     */
    fun effective(stored: String): ViewFilter {
        if (!showFilterRow) return ViewFilter.Everyone
        return ViewFilter.effective(stored, fromReminder = false, people = visible.mapTo(HashSet()) { it.id }) { p ->
            groupsOf(p).mapTo(HashSet()) { it }
        }
    }
}

/** Whether [med] is shown under [filter]: Everyone; one person; one group of one person. */
internal fun ViewFilter.shows(med: MedicationEntity): Boolean = when (this) {
    ViewFilter.Everyone -> true
    is ViewFilter.Person -> med.personId == personId
    is ViewFilter.Group -> med.personId == personId && med.groupName.trim().equals(group, ignoreCase = true)
}

/** Whether something of [personId] (a question, an appointment, a recent dose) is shown under [filter]. */
internal fun ViewFilter.showsPerson(personId: String): Boolean = personIdOrNull.let { it == null || it == personId }

/**
 * `today_banner_muted`: the visible people this device doesn't ring for, while that is true (fresh sync, master on).
 * Empty when nobody is muted, or when EVERYONE is: that is Y's `ring_nobody` banner (RT H8). Read from the same
 * [RingScope] the reminders use, so the banner never disagrees with the ringing.
 */
internal fun mutedBannerPeople(scope: RingScope, visible: List<PersonEntity>): List<PersonEntity> {
    if (!scope.connectedFresh || !scope.master) return emptyList()
    val muted = visible.filter { !scope.ringsFor(it.id) }
    return if (muted.size == visible.size) emptyList() else muted
}

// ---------------- texts ----------------

/** The short tag on every dose surface: label → name's first word → "Person 1" (never "Me"); unknown = "?". */
@Composable
fun personTag(person: PersonEntity?, people: List<PersonEntity>): String =
    com.hazzatur.dosis.ui.common.personDisplay(person, people)

/** The full name (TalkBack, sentences), or the numbered fallback while it is blank. */
@Composable
fun personFullName(person: PersonEntity?, people: List<PersonEntity>): String =
    com.hazzatur.dosis.ui.common.personName(person, people)

/** [personTag] outside composition (snackbars built in coroutines). */
suspend fun personTagText(person: PersonEntity?, people: List<PersonEntity>): String =
    com.hazzatur.dosis.ui.common.personDisplayText(person, people)

/**
 * Bell with a slash ("doesn't ring here"), Material "Filled.NotificationsOff" path data (Apache-2.0, as DosisIcons).
 * Kept here because DosisIcons is not U2's file.
 */
internal val NotificationsOffIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Filled.NotificationsOff", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(
            "M20,18.69L7.84,6.14 5.27,3.49 4,4.76l2.8,2.8v0.01c-0.52,0.99 -0.8,2.16 -0.8,3.42v5l-2,2v1h13.73l2,2L21,19.72l-1,-1.03z" +
                "M12,22c1.11,0 2,-0.89 2,-2h-4c0,1.11 0.89,2 2,2z" +
                "M18,14.68V11c0,-3.08 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68" +
                "c-0.15,0.03 -0.29,0.08 -0.42,0.12 -0.1,0.03 -0.2,0.07 -0.3,0.11h-0.01c-0.01,0 -0.01,0 -0.02,0.01" +
                "c-0.23,0.09 -0.46,0.2 -0.68,0.31 0,0 -0.01,0 -0.01,0.01L18,14.68z",
        ),
        fill = SolidColor(Color.Black),
    ).build()
}
