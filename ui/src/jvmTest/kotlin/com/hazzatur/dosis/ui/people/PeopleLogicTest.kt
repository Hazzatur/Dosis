package com.hazzatur.dosis.ui.people

import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.shared.repo.PersonUsage
import com.hazzatur.dosis.ui.common.PeopleView
import com.hazzatur.dosis.ui.meds.effectiveFilter
import com.hazzatur.dosis.ui.meds.medSections
import com.hazzatur.dosis.ui.meds.shows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure v0.7 people rules (plan-final §2/§6, DECIDED 7/11). Synthetic names only. */
class PeopleLogicTest {
    private val def = PersonEntity.DEFAULT
    private val uno = PersonEntity(id = "person-uno", name = "Persona Uno", label = "Uno", sortOrder = 1, updatedAt = 1, updatedBy = "t")
    private val dos = PersonEntity(id = "person-dos", name = "Persona Dos", label = "Dos", sortOrder = 2, updatedAt = 1, updatedBy = "t")

    private fun med(id: String, person: String = PersonEntity.DEFAULT_ID, group: String = "", stopped: Long? = null) =
        MedicationEntity(id = id, name = "Testamol $id", scheduleJson = "{}", personId = person, groupName = group, stoppedAt = stopped,
            createdAt = 0, updatedAt = 1, updatedBy = "t")

    // ---------- naming prompt: every condition of §6 must hold ----------

    private val showing = NamePromptInputs(
        promptDone = false, defaultName = "", defaultLiveMeds = 2, syncConfigured = false, fullPullDone = false, ringing = false,
    )

    @Test fun promptShowsWhenEveryConditionHolds() {
        assertTrue(NamePromptRule.shouldShow(showing))
        // Sync configured: only after the v0.7 full re-pull (RT C2/C3).
        assertTrue(NamePromptRule.shouldShow(showing.copy(syncConfigured = true, fullPullDone = true)))
    }

    @Test fun promptConditionsTable() {
        val cases = listOf(
            "prompt already done / wizard on fresh install" to showing.copy(promptDone = true),
            "default already named" to showing.copy(defaultName = "Persona Uno"),
            "default owns no live medication" to showing.copy(defaultLiveMeds = 0),
            "sync configured, full re-pull pending" to showing.copy(syncConfigured = true, fullPullDone = false),
            "an alarm is ringing" to showing.copy(ringing = true),
        )
        for ((why, input) in cases) assertFalse(NamePromptRule.shouldShow(input), why)
        // A whitespace-only name is still blank.
        assertTrue(NamePromptRule.shouldShow(showing.copy(defaultName = "  ")))
    }

    @Test fun promptListsThreeMedicineNamesOnlyOnSyncedDevices() {
        val meds = listOf(med("a"), med("b"), med("c"), med("d"), med("x", person = uno.id))
        assertEquals(emptyList(), NamePromptRule.sampleMeds(meds, syncConfigured = false))
        assertEquals(listOf("Testamol a", "Testamol b", "Testamol c"), NamePromptRule.sampleMeds(meds, syncConfigured = true))
    }

    // ---------- 2nd-person gates ----------

    private val owns = PersonUsage(medications = 1, prescriptions = 0, vitals = 0, instructions = 0, appointments = 0)
    private val empty = PersonUsage(0, 0, 0, 0, 0)

    @Test fun blankDefaultOwningRowsMustBeNamedFirst() {
        assertEquals(listOf(AddPersonStep.NAME_DEFAULT_FIRST, AddPersonStep.FORM), AddPersonGates.steps("", owns, syncConfigured = false, visibleCount = 1))
        // Readings alone count as rows too.
        assertEquals(AddPersonStep.NAME_DEFAULT_FIRST, AddPersonGates.steps(" ", owns.copy(medications = 0, vitals = 3), false, 1).first())
        // Named, or owning nothing: straight to the form.
        assertEquals(listOf(AddPersonStep.FORM), AddPersonGates.steps("Persona Uno", owns, false, 1))
        assertEquals(listOf(AddPersonStep.FORM), AddPersonGates.steps("", empty, false, 1))
    }

    @Test fun syncConfiguredChecksTheServerAndWarnsOnTheFirstSecondPerson() {
        assertEquals(
            listOf(AddPersonStep.NAME_DEFAULT_FIRST, AddPersonStep.SERVER_CHECK, AddPersonStep.UPDATE_FIRST_WARNING, AddPersonStep.FORM),
            AddPersonGates.steps("", owns, syncConfigured = true, visibleCount = 1),
        )
        // 2 → 3 people: the server is still checked, the "update every device" warning was already given.
        assertEquals(listOf(AddPersonStep.SERVER_CHECK, AddPersonStep.FORM), AddPersonGates.steps("Persona Uno", owns, true, 2))
    }

    @Test fun serverCheckForAddPerson() = kotlinx.coroutines.runBlocking {
        // No sync, or not configured: allowed.
        assertEquals(AddPersonSupport.NO_SYNC, com.hazzatur.dosis.testing.FakeServices().addPersonSupport())
        assertEquals(AddPersonSupport.NO_SYNC, com.hazzatur.dosis.testing.FakeServices(sync = GatedFakeSyncUi(configured = false)).addPersonSupport())
        // A controller without the v0.7 extras can't prove the server knows people: refused (RT H7).
        assertEquals(AddPersonSupport.UNREACHABLE, com.hazzatur.dosis.testing.FakeServices(sync = FakeSyncUi(configured = true)).addPersonSupport())
        val old = GatedFakeSyncUi().apply { server = AddPersonSupport.OLD_SERVER }
        assertEquals(AddPersonSupport.OLD_SERVER, com.hazzatur.dosis.testing.FakeServices(sync = old).addPersonSupport())
        // The naming prompt's wait: the controller's flag; true without the extras (lead decision).
        assertTrue(com.hazzatur.dosis.testing.FakeServices(sync = FakeSyncUi(configured = true)).fullPullDone())
        assertFalse(com.hazzatur.dosis.testing.FakeServices(sync = GatedFakeSyncUi().apply { fullPull = false }).fullPullDone())
    }

    // ---------- names and labels ----------

    @Test fun nameIsRequiredAndUnique() {
        val people = listOf(def, uno)
        assertEquals(PersonFormCheck.NameError.REQUIRED, PersonForm.check("  ", "", people, null).nameError)
        assertEquals(PersonFormCheck.NameError.TAKEN, PersonForm.check("persona uno", "", people, null).nameError)
        // Editing yourself keeps your own name.
        assertNull(PersonForm.check("Persona Uno", "Uno", people, uno.id).nameError)
    }

    @Test fun labelDefaultsToTheFirstWordAndMustBeUnique() {
        val people = listOf(def, uno)
        val c = PersonForm.check("Niño Prueba", "", people, null)
        assertTrue(c.ok)
        assertEquals("Niño", c.label)
        // Case- and accent-insensitive: "UNO" and "Unó" are taken by "Uno".
        assertEquals(PersonRules.LabelError.TAKEN, PersonForm.check("Otra Persona", "UNO", people, null).labelError)
        assertEquals(PersonRules.LabelError.TAKEN, PersonForm.check("Otra Persona", " Unó ", people, null).labelError)
        // A deleted person keeps its label: still taken.
        val gone = dos.copy(deleted = true)
        assertEquals(PersonRules.LabelError.TAKEN, PersonForm.check("Otra Persona", "dos", listOf(def, gone), null).labelError)
        // The suggestion avoids a taken first word.
        assertEquals("Persona D", PersonForm.check("Persona Dos", "", listOf(def, uno.copy(label = "Persona")), null).label)
    }

    @Test fun similarNamesWarnButDoNotBlock() {
        val c = PersonForm.check("Persona Tres", "Tres", listOf(def, uno), null)
        assertTrue(c.ok)
        assertTrue(c.similarWarning)
    }

    @Test fun labelsAreCutToTwelveCharacters() {
        val c = PersonForm.check("Supercalifragilistico", "", listOf(def), null)
        assertEquals(PersonRules.MAX_LABEL, c.label.length)
    }

    // ---------- colours ----------

    @Test fun everyPaletteColourHasReadableBadgeText() {
        for (argb in PersonPalette) {
            val text = BadgeContrast.textOn(argb)
            assertTrue(BadgeContrast.ratio(argb, text) >= 4.5, "contrast ${BadgeContrast.ratio(argb, text)} for ${argb.toString(16)}")
        }
    }

    @Test fun newPeopleGetTheFirstUnusedColour() {
        assertEquals(PersonPalette[0], firstUnusedPersonColor(listOf(def)))
        assertEquals(PersonPalette[1], firstUnusedPersonColor(listOf(def, uno.copy(colorArgb = PersonPalette[0]))))
        // A deleted person's colour is free again.
        assertEquals(PersonPalette[0], firstUnusedPersonColor(listOf(uno.copy(colorArgb = PersonPalette[0], deleted = true))))
    }

    // ---------- visible people, filter, Meds grouping ----------

    @Test fun anEmptyBlankDefaultIsHiddenOnceSomeoneElseExists() {
        assertEquals(listOf(def), visiblePeopleOf(listOf(def), emptyList()))
        assertEquals(listOf(uno), visiblePeopleOf(listOf(def, uno), emptyList()))
        assertEquals(listOf(def, uno), visiblePeopleOf(listOf(def, uno), listOf(med("a"))))
        assertEquals(listOf(def.copy(name = "Persona Cero"), uno), visiblePeopleOf(listOf(def.copy(name = "Persona Cero"), uno), emptyList()))
        assertEquals(listOf(def), visiblePeopleOf(listOf(def, dos.copy(deleted = true)), emptyList()))
    }

    @Test fun filterRowHiddenWithOnePersonAndNoGroups() {
        assertFalse(PeopleView(listOf(def), listOf(med("a"))).showFilterRow)
        assertTrue(PeopleView(listOf(def), listOf(med("a", group = "Suplementos"))).showFilterRow)
        assertTrue(PeopleView(listOf(def, uno), listOf(med("a"))).showFilterRow)
        assertFalse(PeopleView(listOf(def), listOf(med("a"))).multiple)
    }

    @Test fun filterPicksPersonOrGroupAndFallsBackToEveryone() {
        val meds = listOf(med("a"), med("b", uno.id, "Suplementos"), med("c", uno.id))
        val view = PeopleView(listOf(def, uno), meds)
        val p = effectiveFilter(ViewFilter.Person(uno.id).encode(), view)
        assertEquals(listOf("b", "c"), meds.filter { p.shows(it) }.map { it.id })
        val g = effectiveFilter(ViewFilter.Group(uno.id, "suplementos").encode(), view)
        // The stored group must exist exactly (the chips store the shown name); unknown → Everyone.
        assertEquals(ViewFilter.Everyone, g)
        val g2 = effectiveFilter(ViewFilter.Group(uno.id, "Suplementos").encode(), view)
        assertEquals(listOf("b"), meds.filter { g2.shows(it) }.map { it.id })
        assertEquals(ViewFilter.Everyone, effectiveFilter(ViewFilter.Person("person-gone").encode(), view))
    }

    @Test fun medsAreGroupedPersonThenGroup() {
        val meds = listOf(
            med("u2", uno.id, "Suplementos"), med("d1"), med("u1", uno.id), med("u3", uno.id, "Receta"), med("q", "person-unknown"),
        )
        val view = PeopleView(listOf(def, uno), meds)
        val sections = medSections(meds, view)
        assertEquals(
            listOf(
                Triple(PersonEntity.DEFAULT_ID, "", true),
                Triple(uno.id, "", true),
                Triple(uno.id, "Receta", false),
                Triple(uno.id, "Suplementos", false),
                Triple("person-unknown", "", true),
            ),
            sections.map { Triple(it.personId, it.group, it.showPerson) },
        )
        assertEquals(listOf(false, false, true, true, false), sections.map { it.showGroup })
        assertEquals(listOf("d1"), sections[0].meds.map { it.id })
    }

    @Test fun onePersonWithoutGroupsIsTheV06List() {
        val meds = listOf(med("a"), med("b"))
        val sections = medSections(meds, PeopleView(listOf(def), meds))
        assertEquals(1, sections.size)
        assertFalse(sections[0].showPerson)
        assertFalse(sections[0].showGroup)
    }
}
