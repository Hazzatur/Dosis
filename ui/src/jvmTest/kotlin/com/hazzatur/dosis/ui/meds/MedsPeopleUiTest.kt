package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.people.PeopleFixture
import com.hazzatur.dosis.ui.people.waitForGone
import com.hazzatur.dosis.ui.people.waitForText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Meds with people (plan §6): person → group list, filter chips, person in the editor, Move. Synthetic data only. */
@OptIn(ExperimentalTestApi::class)
class MedsPeopleUiTest {
    private val saved = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun ComposeUiTest.showMeds(s: FakeServices) {
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides s) {
                    MedsScreen(PaddingValues(0.dp), remember { SnackbarHostState() })
                }
            }
        }
    }

    /** Uno (default person, named) has Testamol; Dos has Placebina in the group "Suplementos". */
    private fun household(): Pair<FakeServices, String> {
        val s = PeopleFixture.services()
        PeopleFixture.nameDefault(s)
        val dos = PeopleFixture.addPerson(s)
        PeopleFixture.addMed(s, "Testamol")
        PeopleFixture.addMed(s, "Placebina", dos.id, group = "Suplementos")
        return s to dos.id
    }

    @Test fun onePersonLooksLikeV06() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        showMeds(s)
        waitForText("Testamol")
        onNodeWithText("Everyone").assertDoesNotExist()
        onNodeWithText("Person 1").assertDoesNotExist()
        onNodeWithContentDescription("Person 1").assertDoesNotExist()
    }

    @Test fun twoPeopleAreGroupedAndFiltered() = runComposeUiTest {
        val (s, dos) = household()
        showMeds(s)
        waitForText("Placebina")
        onNodeWithText("Everyone").assertExists()
        onNodeWithText("Persona Uno").assertExists()
        onNodeWithText("Persona Dos").assertExists()
        onNodeWithText("Suplementos").assertExists() // Dos's group heading
        onNodeWithText("Dos").performClick()
        waitForGone("Testamol")
        onNodeWithText("Placebina").assertExists()
        // The group row appears for the selected person, and the one-time hint.
        onNodeWithText("All groups").assertExists()
        onNodeWithText("Filters only change what you see. Reminders still ring as set for this device.").assertExists()
        waitUntil(timeoutMillis = 10_000) { runBlocking { s.settings.current().viewFilter } == ViewFilter.Person(dos).encode() }
        assertTrue(runBlocking { s.settings.current().filterHintShown })
        onNodeWithText("Everyone").performClick()
        waitForText("Testamol")
    }

    @Test fun aFilterForAPersonWithoutMedicinesSaysSo() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.nameDefault(s)
        val tres = PeopleFixture.addPerson(s, "Niño Prueba", "Niño")
        PeopleFixture.addMed(s, "Testamol")
        runBlocking { s.settings.setViewFilter(ViewFilter.Person(tres.id).encode()) }
        showMeds(s)
        waitForText("No medicines yet · Niño")
    }

    @Test fun newMedicineDefaultsToTheFilteredPersonAndNamesIt() = runComposeUiTest {
        val (s, dos) = household()
        runBlocking { s.settings.setViewFilter(ViewFilter.Person(dos).encode()) }
        showMeds(s)
        waitForText("Placebina")
        onNodeWithText("Add medicine", useUnmergedTree = true).performClick()
        waitForText("Add medicine · Dos")
        onNodeWithText("Person").assertExists()
        onNodeWithText("Group (optional)").performScrollTo().assertExists()
        // The filter had no group: the new medicine has none.
        onNodeWithText("Suplementos").assertDoesNotExist()
        onNodeWithText("Persona Uno").performScrollTo().performClick()
        waitForText("Add medicine · Uno")
    }

    @Test fun moveMedicineToAnotherPersonTakesItsHistory() = runComposeUiTest {
        val (s, dos) = household()
        val testamol = runBlocking { s.db.medications().all().first { it.name == "Testamol" } }
        val taken = runBlocking { s.db.doses().forMedication(testamol.id).count { it.status == DoseStatus.TAKEN } }
        showMeds(s)
        waitForText("Testamol")
        onNodeWithText("Testamol").performClick()
        waitForText("Edit medicine · Uno")
        onNodeWithText("Move to another person…").performScrollTo().performClick()
        waitForText("Persona Dos")
        onNodeWithText("Persona Dos").performClick()
        waitForText("Move to Persona Dos?")
        onNodeWithText("Its dose history moves too. From now on its reminders show Dos.").assertExists()
        onNodeWithText("OK").performClick()
        waitForText("Edit medicine · Dos")
        val moved = runBlocking { s.db.medications().byId(testamol.id)!! }
        assertEquals(dos, moved.personId)
        assertTrue(moved.personAt > testamol.personAt)
        assertEquals(taken, runBlocking { s.db.doses().forMedication(testamol.id).count { it.status == DoseStatus.TAKEN } })
        // The move is saved already: closing doesn't ask to discard, and saving keeps the new person.
        onNodeWithContentDescription("Close").performClick()
        waitForText("Stop course")
        onNodeWithText("Discard changes?").assertDoesNotExist()
    }

    @Test fun savingAStaleEditorNeverMovesTheMedicineBack() = runBlocking {
        val (s, dos) = household()
        val med = s.db.medications().all().first { it.name == "Testamol" }
        val l = loadEditor(s, med.id, null) { it.toString() }
        // Moved elsewhere (another device, or the Move button) while the editor was open.
        s.repo.movePerson(med.id, dos)
        val v = l.initial.copy(name = "Testamol forte")
        saveEditor(s, med, v.toDraft(med.id, s.zone.id, true)!!, v, null, scheduleChanged = false)
        val saved = s.db.medications().byId(med.id)!!
        assertEquals("Testamol forte", saved.name)
        assertEquals(dos, saved.personId)
    }

    @Test fun groupEditsAreSaved() = runBlocking {
        val (s, _) = household()
        val med = s.db.medications().all().first { it.name == "Testamol" }
        val l = loadEditor(s, med.id, null) { it.toString() }
        val v = l.initial.copy(group = "Receta")
        saveEditor(s, med, v.toDraft(med.id, s.zone.id, true)!!, v, null, scheduleChanged = false)
        assertEquals("Receta", s.db.medications().byId(med.id)!!.groupName)
    }

    @Test fun newMedicineTakesTheFilteredGroupAndNeverAGonePerson() = runBlocking {
        val (s, dos) = household()
        val l = loadEditor(s, null, null, ViewFilter.Group(dos, "Suplementos")) { it.toString() }
        assertEquals(dos, l.initial.personId)
        assertEquals("Suplementos", l.initial.group)
        val gone = loadEditor(s, null, null, ViewFilter.Person("person-gone")) { it.toString() }
        assertEquals(com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID, gone.initial.personId)
        // "Start a new course" keeps the old course's person and group.
        val next = loadEditor(s, null, l.initial.copy(name = "Placebina"), ViewFilter.Everyone) { it.toString() }
        assertEquals(dos, next.initial.personId)
        assertEquals("Suplementos", next.initial.group)
    }
}
