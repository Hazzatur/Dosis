package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.report.LocalPersonPicker
import com.hazzatur.dosis.ui.report.TestPeople
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Settings → Data in a household (plan v0.7 §3, RT copy 5, 6, 6b, 8, 13): a v1 backup asks whose data it is (no
 * preselection), the collision guard refuses with "Restore into …", a v2 backup lists its new people, Replace names
 * the people who lose everything, the CSV asks whose data, the pinned v0.6 copy has its label. Synthetic data only.
 */
@OptIn(ExperimentalTestApi::class)
class DataPeopleUiTest {
    private val saved = Locale.getDefault()
    private val services = FakeServices()

    @AfterTest fun restore() {
        services.db.close()
        Locale.setDefault(saved)
    }

    private fun med(id: String, name: String, personId: String = PersonEntity.DEFAULT_ID) =
        MedicationEntity(id = id, name = name, scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x", personId = personId)

    private fun backup(version: Int, vararg meds: MedicationEntity, people: List<PersonEntity> = emptyList()) = Backup(
        version = version, exportedAt = 1_797_000_000_000L, prescriptions = emptyList(), medications = meds.toList(),
        doses = emptyList(), vitals = emptyList(), instructions = emptyList(), appointments = emptyList(), people = people,
    )

    private fun copy(b: Backup, reason: String = "pre-restore") {
        services.safetyCopies.copies.add(SafetyCopy(id = "copy-${services.safetyCopies.copies.size + 1}", at = 1_797_000_000_000L, reason = reason) to b)
    }

    /** Uno (default) owns Testamol (m1); Dos owns Placebina (m2). */
    private fun household(): List<String> = runBlocking {
        val ids = TestPeople.household(services, "Persona Dos" to "Dos")
        services.db.medications().upsert(med("m1", "Testamol", ids[0]), med("m2", "Placebina", ids[1]))
        ids
    }

    private fun ComposeUiTest.show() {
        val locale = Locale.US
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dt, LocalPersonPicker provides TestPeople.picker) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { DataExtras() }
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.enabled(text: String) =
        waitUntil(timeoutMillis = 15_000) { runCatching { onNodeWithText(text).assertIsEnabled() }.isSuccess }

    private fun ComposeUiTest.openCopy(n: Int = 1) {
        waitFor("Safety copies ($n)")
        onNodeWithText("Safety copies ($n)").performScrollTo().performClick()
        waitFor("Restore this copy")
        onAllNodesWithText("Restore this copy")[0].performScrollTo().performClick()
        waitFor("Merge this backup?")
    }

    @Test fun aV1BackupAsksWhoseDataAndGoesToThatPerson() = runComposeUiTest {
        val ids = household()
        copy(backup(1, med("m9", "Ficticina")))
        show()
        openCopy()
        onNodeWithText("Whose data is in this backup?").assertExists()
        onNodeWithText("Backups from before version 0.7 don't say whose medicines they are.").assertExists()
        // No preselection: Merge and Replace wait for the choice.
        onNodeWithText("Merge").assertIsNotEnabled()
        onNodeWithText("Replace all data…").assertIsNotEnabled()
        onNodeWithText("pick:Persona Dos").performScrollTo().performClick()
        enabled("Merge")
        onNodeWithText("Merge").performClick()
        waitUntil(timeoutMillis = 15_000) { runBlocking { services.db.medications().byId("m9") } != null }
        assertEquals(ids[1], runBlocking { services.db.medications().byId("m9")!!.personId })
        // Existing rows keep their person.
        assertEquals(ids[0], runBlocking { services.db.medications().byId("m1")!!.personId })
    }

    @Test fun aCollisionIsRefusedAndOffersTheOwner() = runComposeUiTest {
        val ids = household()
        // The backup has Testamol (m1), which is Uno's here.
        copy(backup(1, med("m1", "Testamol"), med("m9", "Ficticina")))
        show()
        openCopy()
        onNodeWithText("pick:Persona Dos").performScrollTo().performClick()
        waitFor("This backup has medicines that already belong to Persona Uno. Restore it into Persona Uno, or cancel.")
        onNodeWithText("Merge").assertIsNotEnabled()
        onNodeWithText("Restore into Persona Uno").performScrollTo().performClick()
        enabled("Merge")
        onNodeWithText("Merge").performClick()
        waitUntil(timeoutMillis = 15_000) { runBlocking { services.db.medications().byId("m9") } != null }
        assertEquals(ids[0], runBlocking { services.db.medications().byId("m9")!!.personId })
    }

    @Test fun aV2BackupFromAnotherHouseholdListsItsNewPeople() = runComposeUiTest {
        household()
        val other = PersonEntity(id = PersonEntity.DEFAULT_ID, name = "Niño Prueba", label = "Niño", updatedAt = 5, updatedBy = "y")
        copy(backup(2, med("m7", "Ejemplina"), people = listOf(other)))
        show()
        openCopy()
        waitFor("This backup has people that aren't on this device: Niño Prueba. They'll be added as new people.")
        enabled("Merge")
        onNodeWithText("Whose data is in this backup?").assertDoesNotExist()
    }

    @Test fun replaceNamesWhoLosesEverything() = runComposeUiTest {
        household()
        copy(backup(1, med("m9", "Ficticina")))
        show()
        openCopy()
        onNodeWithText("pick:Persona Uno").performScrollTo().performClick()
        enabled("Replace all data…")
        onNodeWithText("Replace all data…").performClick()
        waitFor("Replace all data?")
        waitFor("This also removes everything for Persona Dos.")
        onNodeWithText("Cancel").performClick()
    }

    @Test fun theCsvAsksWhoseDataFirst() = runComposeUiTest {
        household()
        show()
        waitFor("Export dose history (CSV)")
        onNodeWithText("Export dose history (CSV)").performScrollTo().performClick()
        waitFor("Whose data do you want to export?")
        onNodeWithText("Continue").assertIsNotEnabled()
        onNodeWithText("pick:Persona Dos").performClick()
        enabled("Continue")
        onNodeWithText("Cancel").performClick()
    }

    @Test fun onePersonAsksNothingAndThePinnedCopyIsLabelled() = runComposeUiTest {
        copy(backup(1, med("m9", "Ficticina")), reason = "pinned-v06")
        show()
        waitFor("Safety copies (1)")
        onNodeWithText("Safety copies (1)").performScrollTo().performClick()
        waitFor("Copy from before the update (v0.6)")
        onAllNodesWithText("Restore this copy")[0].performScrollTo().performClick()
        waitFor("Merge this backup?")
        onNodeWithText("Whose data is in this backup?").assertDoesNotExist()
        enabled("Merge")
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Export vitals (CSV)").performScrollTo().performClick()
        waitFor("Health information")
        onNodeWithText("Whose data do you want to export?").assertDoesNotExist()
        enabled("Continue")
    }
}
