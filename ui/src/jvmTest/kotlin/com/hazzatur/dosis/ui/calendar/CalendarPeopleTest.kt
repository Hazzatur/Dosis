package com.hazzatur.dosis.ui.calendar

import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.ui.calendar.CalendarFixture.at
import com.hazzatur.dosis.ui.calendar.CalendarFixture.date
import com.hazzatur.dosis.ui.today.PeopleInfo
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * v0.7 Calendar (SHOULD, plan-final §6): in Everyone a day shows the WORST status of any person, never an average;
 * the filter keeps only that person's (or group's) doses. Synthetic "Persona Uno" / "Persona Dos".
 */
class CalendarPeopleTest {
    private val uno = PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno")
    private val dos = PersonEntity(id = "person-dos", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 1, updatedBy = "t")

    private val unoMed = CalendarFixture.meds[0] // Testamol, default person
    private val dosMed = MedicationEntity(
        id = "med-dosamol", name = "Dosamol", doseAmount = 1.0, doseUnit = "tablet", scheduleJson = "{}",
        createdAt = 0, updatedAt = 0, updatedBy = "t", personId = dos.id, groupName = "Supplements",
    )

    private fun dose(med: MedicationEntity, day: Int, hour: Int, status: DoseStatus) = at(2026, 12, day, hour).let { p ->
        DoseEntity(
            id = DoseEntity.idFor(med.id, p), medicationId = med.id, plannedAt = p, status = status,
            actualAt = if (status == DoseStatus.TAKEN) p else null, updatedAt = 0, updatedBy = "t",
        )
    }

    // Dec 12: Uno took 2 of 2, Dos took 0 of 1 (skipped) → Uno ALL_TAKEN, Dos NONE_TAKEN → day NONE_TAKEN (not PARTIAL).
    // Dec 13: Uno 1 of 1, Dos 1 of 2 → PARTIAL.
    private val doses = listOf(
        dose(unoMed, 12, 8, DoseStatus.TAKEN), dose(unoMed, 12, 20, DoseStatus.TAKEN), dose(dosMed, 12, 9, DoseStatus.SKIPPED),
        dose(unoMed, 13, 8, DoseStatus.TAKEN), dose(dosMed, 13, 9, DoseStatus.TAKEN), dose(dosMed, 13, 21, DoseStatus.SKIPPED),
    )
    private val meds = listOf(unoMed, dosMed)
    private val people = PeopleInfo(listOf(uno, dos), meds)

    private fun build(filter: ViewFilter = ViewFilter.Everyone, p: PeopleInfo = people) = buildCalendarData(
        CalMode.WEEK, date(14), date(7), date(14), DayOfWeek.MONDAY,
        doses, meds, emptyList(), emptyList(), at(2026, 12, 14, 9), CalendarFixture.zone, p, filter.encode(),
    )

    @Test fun everyone_shows_the_worst_status_of_any_person() {
        val d = build()
        assertTrue(d.people.multiple)
        assertEquals(DayKind.NONE_TAKEN, d.days.getValue(date(12)).kind)
        assertEquals(DayKind.PARTIAL, d.days.getValue(date(13)).kind)
        // The counts stay the whole day's.
        assertEquals(2, d.days.getValue(date(12)).taken)
        assertEquals(3, d.days.getValue(date(12)).dueSoFar)
    }

    @Test fun a_person_filter_shows_only_that_persons_doses() {
        val unoDays = build(ViewFilter.Person(PersonEntity.DEFAULT_ID))
        assertEquals(ViewFilter.Person(PersonEntity.DEFAULT_ID), unoDays.filter)
        assertTrue(unoDays.doses.all { it.first.medicationId == unoMed.id })
        assertEquals(DayKind.ALL_TAKEN, unoDays.days.getValue(date(12)).kind)
        val dosDays = build(ViewFilter.Group(dos.id, "Supplements"))
        assertTrue(dosDays.doses.all { it.first.medicationId == dosMed.id })
        assertEquals(DayKind.NONE_TAKEN, dosDays.days.getValue(date(12)).kind)
    }

    @Test fun one_person_is_unchanged_and_ignores_a_stored_filter() {
        val single = PeopleInfo(listOf(uno), listOf(unoMed))
        val d = buildCalendarData(
            CalMode.WEEK, date(14), date(7), date(14), DayOfWeek.MONDAY,
            doses.filter { it.medicationId == unoMed.id }, listOf(unoMed), emptyList(), emptyList(),
            at(2026, 12, 14, 9), CalendarFixture.zone, single, ViewFilter.Person("person-gone").encode(),
        )
        assertEquals(ViewFilter.Everyone, d.filter)
        assertEquals(DayKind.ALL_TAKEN, d.days.getValue(date(12)).kind)
    }

    @Test fun worst_kind_with_one_tally_equals_kind_of() {
        val all = CalendarFixture.doses.filter { it.medicationId == CalendarFixture.TESTAMOL }
        for (day in 11..15) {
            val list = all.filter { dayOf(it.plannedAt, CalendarFixture.zone) == date(day) }.map { it to com.hazzatur.dosis.shared.repo.DoseState.TAKEN }
            val t = com.hazzatur.dosis.shared.repo.DoseLogic.tally(list)
            assertEquals(kindOf(t), worstKind(listOf(t)))
        }
        assertEquals(DayKind.NONE, worstKind(emptyList()))
    }
}
