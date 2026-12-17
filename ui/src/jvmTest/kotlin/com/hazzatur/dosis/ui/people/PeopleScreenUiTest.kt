package com.hazzatur.dosis.ui.people

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Settings → People: list, add with its gates (DECIDED 7/11, RT H7), edit, delete rules. Synthetic data only. */
@OptIn(ExperimentalTestApi::class)
class PeopleScreenUiTest {
    private val saved = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    private var shownMeds: String? = null

    private fun ComposeUiTest.showPeople(s: FakeServices) {
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides s) {
                    PeopleScreen(PaddingValues(0.dp), onClose = {}, onShowMeds = { shownMeds = it })
                }
            }
        }
    }

    private fun ComposeUiTest.typeInto(field: Int, text: String) {
        val node = onAllNodes(hasSetTextAction())[field]
        node.performTextClearance()
        node.performTextInput(text)
    }

    private fun people(s: FakeServices) = runBlocking { s.repo.people() }

    @Test fun blankDefaultOwningMedicinesMustBeNamedBeforeASecondPerson() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        showPeople(s)
        waitForText("Person 1")
        onNodeWithText("1 medicine").assertExists()
        onNodeWithText("Add person").performClick()
        // Gate (a): the inline name step comes first.
        waitForText("First, give a name to the person these medicines are for.")
        onNodeWithText("Who are these medicines for?").assertExists()
        onNodeWithText("Save").performClick()
        onNodeWithText("Enter a name.").assertExists()
        typeInto(0, "Persona Uno")
        onNodeWithText("Save").performClick()
        // Then the add form itself.
        waitForGone("First, give a name to the person these medicines are for.")
        waitForText("Add person")
        typeInto(0, "Persona Dos")
        onNodeWithText("Persona D").assertExists() // the suggested label avoids the taken "Persona"
        onNodeWithText("Save").performClick()
        waitForText("Persona Dos")
        val all = people(s)
        assertEquals(listOf("Persona Uno", "Persona Dos"), all.map { it.name })
        assertEquals(listOf("Persona", "Persona D"), all.map { it.label })
        assertEquals(PersonEntity.DEFAULT_ID, all.first().id)
    }

    @Test fun syncConfiguredWarnsToUpdateEveryDeviceFirst() = runComposeUiTest {
        val sync = GatedFakeSyncUi()
        val s = PeopleFixture.services(sync)
        PeopleFixture.addMed(s, "Testamol")
        PeopleFixture.nameDefault(s)
        showPeople(s)
        waitForText("Persona Uno")
        onNodeWithText("Add person").performClick()
        waitForText("Update every device first")
        assertEquals(1, sync.serverChecks)
        onNodeWithText("Older versions of Dosis (before 0.7)", substring = true).assertExists()
        onNodeWithText("All updated, continue").performClick()
        waitForText("Short label")
        typeInto(0, "Persona Dos")
        onNodeWithText("Save").performClick()
        waitForText("Persona Dos")
        assertEquals(2, people(s).size)
    }

    @Test fun anOldServerRefusesAddPerson() = runComposeUiTest {
        val sync = GatedFakeSyncUi().apply { server = AddPersonSupport.OLD_SERVER }
        val s = PeopleFixture.services(sync)
        PeopleFixture.nameDefault(s)
        showPeople(s)
        waitForText("Persona Uno")
        onNodeWithText("Add person").performClick()
        // The refusal (Y's PeopleSupportDialog after merge: sync_old_server_*), never the warning or the form.
        waitForText("OK")
        assertEquals(1, sync.serverChecks)
        onNodeWithText("Update every device first").assertDoesNotExist()
        onNodeWithText("Short label").assertDoesNotExist()
        onNodeWithText("OK").performClick()
        waitForGone("OK")
        assertEquals(1, people(s).size)
    }

    @Test fun anUnwiredSyncFailsClosed() = runComposeUiTest {
        val s = PeopleFixture.services(FakeSyncUi(configured = true))
        PeopleFixture.nameDefault(s)
        showPeople(s)
        waitForText("Persona Uno")
        onNodeWithText("Add person").performClick()
        waitForText("Can't reach the server", substring = true)
        onNodeWithText("Short label").assertDoesNotExist()
        assertEquals(1, people(s).size)
    }

    @Test fun deleteIsRefusedWhileThePersonHasMedicines() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.nameDefault(s)
        val dos = PeopleFixture.addPerson(s)
        PeopleFixture.addMed(s, "Placebina", dos.id)
        val tres = PeopleFixture.addPerson(s, "Niño Prueba", "Niño")
        showPeople(s)
        waitForText("Persona Dos")
        // The default person has no Delete.
        onNodeWithText("Persona Uno").performClick()
        waitForText("Short label")
        onNodeWithText("Delete person").assertDoesNotExist()
        onNodeWithText("Cancel").performClick()
        // In use: explain + "Show their medicines".
        onNodeWithText("Persona Dos").performClick()
        waitForText("Delete person")
        onNodeWithText("Delete person").performClick()
        waitForText("Can't delete Persona Dos yet")
        onNodeWithText("Show their medicines").performClick()
        assertEquals(dos.id, shownMeds)
        // Empty: confirm, then a tombstone.
        onNodeWithText("Niño Prueba").performClick()
        waitForText("Delete person")
        onNodeWithText("Delete person").performClick()
        waitForText("Delete Niño Prueba?")
        onNodeWithText("Delete").performClick()
        waitForGone("Niño Prueba")
        val gone = assertNotNull(runBlocking { s.repo.person(tres.id) })
        assertTrue(gone.deleted)
        assertEquals("Niño", gone.label) // the tombstone keeps its label
    }

    @Test fun aTakenLabelIsRefused() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.nameDefault(s)
        PeopleFixture.addPerson(s)
        showPeople(s)
        waitForText("Persona Dos")
        onNodeWithText("Persona Dos").performClick()
        waitForText("Short label")
        typeInto(1, "UNO")
        waitForText("Another person already uses this label.")
        onNodeWithText("Save").performClick()
        onNodeWithText("Another person already uses this label.").assertExists()
        assertEquals("Dos", people(s).last().label)
        typeInto(1, "D")
        onNodeWithText("Save").performClick()
        waitForGone("Short label")
        waitUntil(timeoutMillis = 10_000) { people(s).last().label == "D" }
    }

    @Test fun ringStatusShowsOnlyWhileConnected() = runComposeUiTest {
        val s = PeopleFixture.services(GatedFakeSyncUi())
        PeopleFixture.nameDefault(s)
        val dos = PeopleFixture.addPerson(s)
        runBlocking { s.settings.setRingMuted(dos.id, true) }
        showPeople(s)
        waitForText("Rings here", substring = true)
        onNodeWithText("Doesn't ring here", substring = true).assertExists()
    }
}
