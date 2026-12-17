package com.hazzatur.dosis.ui.report

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.ShareSheet
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The report dialog in a household (plan v0.7 §6): a required person choice first (no preselection with 2+ people),
 * the header names the person, nothing of another person gets in, the unassigned note, a person change clears what
 * the previous person's report left. Synthetic data only.
 */
@OptIn(ExperimentalTestApi::class)
class ReportPeopleUiTest {
    private val saved = Locale.getDefault()
    private val services = FakeServices()

    @AfterTest fun restore() {
        services.db.close()
        Locale.setDefault(saved)
    }

    private class RecordingSheet : ShareSheet {
        val files = mutableListOf<Pair<String, String>>()
        override val canShare: Boolean get() = false
        override fun shareText(text: String, chooserTitle: String) { files += "text" to text }
        override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) { files += name to bytes.decodeToString() }
    }

    /** Persona Uno: the v0.6 fixture. Persona Dos: Probarina 20 mg daily at 09:00 from Dec 10. Niño Prueba: nothing. */
    private fun seed(ghostReading: Boolean = false): List<String> = runBlocking {
        val ids = TestPeople.household(services, "Persona Dos" to "Dos", "Niño Prueba" to "Niño")
        ReportFixture.seed(services.db, ReportFixture.full())
        val spec = DosisRepository.scheduleJson.encodeToString(
            ScheduleSpec.serializer(), ScheduleSpec(ScheduleRule.TimesOfDay(LocalDate(2026, 12, 10), listOf(LocalTime(9, 0))), EndCondition.Never, services.zone.id),
        )
        val med = MedicationEntity(id = "dos-1", name = "Probarina", strength = "20 mg", scheduleJson = spec, createdAt = 0, updatedAt = 1, updatedBy = "t", personId = ids[1])
        services.db.medications().upsert(med)
        services.db.doses().upsertAll((10..13).map { d ->
            val p = ReportFixture.ms(d, 9)
            DoseEntity(id = DoseEntity.idFor(med.id, p), medicationId = med.id, plannedAt = p, status = DoseStatus.TAKEN, actualAt = p, updatedAt = 1, updatedBy = "t")
        })
        if (ghostReading) services.db.vitals().upsert(
            VitalEntity(id = "ghost-1", takenAt = ReportFixture.ms(12, 8), temperatureC = 37.1, updatedAt = 1, updatedBy = "t", personId = "person-ghost"),
        )
        ids
    }

    private fun ComposeUiTest.show(sheet: ShareSheet) {
        val locale = Locale.forLanguageTag("en-US")
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(
                    LocalServices provides services, LocalDateTimeText provides dt, LocalReportShareSheet provides sheet,
                    LocalPersonPicker provides TestPeople.picker,
                ) { ReportDialog(onDismiss = {}) }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.click(label: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
    }

    private fun ComposeUiTest.save(sheet: RecordingSheet, label: String = "Save as text"): String {
        val n = sheet.files.size
        click(label)
        waitUntil(timeoutMillis = 10_000) { sheet.files.size > n }
        return sheet.files.last().second
    }

    @Test fun aPersonMustBeChosenAndTheReportHoldsOnlyTheirData() = runComposeUiTest {
        seed()
        val sheet = RecordingSheet()
        show(sheet)
        waitFor("pick:Persona Dos")
        onNodeWithText("Person").assertExists()
        onNodeWithText("Includes only this person's medicines, doses, readings, questions and appointments.").assertExists()
        // No preselection: nothing can be made yet.
        onNodeWithText("Save as text").performScrollTo().assertIsNotEnabled()
        onNodeWithText("Save doses as CSV").assertIsNotEnabled()

        onNodeWithText("pick:Persona Dos").performClick()
        val dos = save(sheet)
        assertTrue("Patient: Persona Dos" in dos, "header names the person")
        assertTrue("Probarina" in dos)
        assertFalse("Testamol" in dos || "Persona Uno" in dos)
        val dosCsv = save(sheet, "Save doses as CSV")
        assertTrue(dosCsv.lineSequence().first().endsWith(",person"))
        assertTrue("\"Persona Dos\"" in dosCsv && "Testamol" !in dosCsv)

        onNodeWithText("pick:Persona Uno").performScrollTo().performClick()
        val uno = save(sheet)
        assertTrue("Patient: Persona Uno" in uno && "Testamol" in uno)
        assertFalse("Probarina" in uno || "Persona Dos" in uno)
    }

    @Test fun changingThePersonClearsThePreviousResult() = runComposeUiTest {
        seed()
        val sheet = RecordingSheet()
        show(sheet)
        waitFor("pick:Niño Prueba")
        onNodeWithText("pick:Niño Prueba").performClick()
        save(sheet)
        waitFor("Nothing was recorded in these dates.")
        onNodeWithText("pick:Persona Uno").performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Nothing was recorded in these dates.")).fetchSemanticsNodes().isEmpty() }
        // The patient field follows the person (prefilled with the NAME), so the next file names Uno.
        assertTrue("Patient: Persona Uno" in save(sheet))
    }

    @Test fun entriesOfAnUnknownPersonAreLeftOutAndCounted() = runComposeUiTest {
        seed(ghostReading = true)
        val sheet = RecordingSheet()
        show(sheet)
        waitFor("1 entry has no person and isn't included.")
        click("Whose is this?")
        waitFor("Unknown person. Update Dosis on every device.")
        onNodeWithText("OK").performClick()
        onNodeWithText("pick:Persona Uno").performScrollTo().performClick()
        assertFalse("37.1" in save(sheet))
    }

    @Test fun onePersonLooksLikeV06() = runComposeUiTest {
        runBlocking { ReportFixture.seed(services.db, ReportFixture.full()) }
        val sheet = RecordingSheet()
        show(sheet)
        val text = save(sheet)
        assertFalse("Patient:" in text)
        onNodeWithText("Includes only this person's medicines, doses, readings, questions and appointments.").assertDoesNotExist()
        onNodeWithText("pick:", substring = true).assertDoesNotExist()
        assertTrue(save(sheet, "Save doses as CSV").lineSequence().first().endsWith(",unit"))
    }
}
