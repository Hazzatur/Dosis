package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.DateTimeText
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test

/** CarePlanScreen with an appointment, a question and an isolation instruction ("now" = Mon 2026-12-14). */
@OptIn(ExperimentalTestApi::class)
class CarePlanScreenUiTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun dtt(services: FakeServices, tag: String): DateTimeText =
        JvmDateTimeText(locale = { Locale.forLanguageTag(tag) }, zone = { java.time.ZoneId.of(services.zone.id) })

    private fun fill(s: FakeServices) = runBlocking {
        s.repo.saveAppointment(
            AppointmentEntity(id = "a1", title = "Follow-up visit", date = "2026-12-18", time = "09:30", location = "Clinic 3", updatedAt = 0, updatedBy = "")
        )
        s.repo.saveAppointment(AppointmentEntity(id = "a0", title = "Lab tests", date = "2026-12-01", updatedAt = 0, updatedBy = ""))
        s.repo.saveInstruction(
            InstructionEntity(id = "q1", kind = InstructionKind.QUESTION, text = "Can I take Placebina with food?", updatedAt = 0, updatedBy = "")
        )
        s.repo.saveInstruction(
            InstructionEntity(
                id = "i1", kind = InstructionKind.ISOLATION, text = "Stay home, separate room",
                startDate = "2026-12-10", endDate = "2026-12-20", updatedAt = 0, updatedBy = "",
            )
        )
    }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.seen(matcher: SemanticsMatcher) {
        onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(matcher)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ComposeUiTest.seen(text: String) = seen(hasText(text))

    private fun ComposeUiTest.show(services: FakeServices, tag: String) {
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dtt(services, tag)) {
                    CarePlanScreen(PaddingValues(), SnackbarHostState()) { Text("Header") }
                }
            }
        }
    }

    @Test fun rendersInEnglishWithDoctorViewAndQuickAdd() {
        Locale.setDefault(Locale.forLanguageTag("en-US"))
        val services = FakeServices()
        fill(services)
        val t = dtt(services, "en-US")
        runComposeUiTest {
            show(services, "en-US")
            waitForText("Follow-up visit")
            onNodeWithText("Header").assertExists()
            onNodeWithText("Appointments").assertExists()
            onNodeWithText(t.dateMedium(LocalDate(2026, 12, 18)) + " · " + t.time(LocalTime(9, 30))).assertExists()
            onNodeWithText("Clinic 3").assertExists()
            seen("Questions for the doctor or pharmacist")
            seen("Can I take Placebina with food?")
            seen("Share with doctor")
            seen("Isolation")
            seen("Stay home, separate room")
            seen(t.dateMedium(LocalDate(2026, 12, 10)) + " – " + t.dateMedium(LocalDate(2026, 12, 20)))
            seen("Past appointments")
            seen("Lab tests")

            // Quick-add a question.
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasSetTextAction())
            onAllNodes(hasSetTextAction()).onFirst().performTextInput("  Is Testamol safe at night?  ")
            onNodeWithContentDescription("Add").performClick()
            waitUntil(timeoutMillis = 10_000) {
                runBlocking { services.db.instructions().observeAll().first() }.any { it.text == "Is Testamol safe at night?" }
            }
            seen("Is Testamol safe at night?")

            // Large-text view for the appointment.
            seen("Show to doctor")
            onNodeWithText("Show to doctor").performClick()
            waitForText("1. Can I take Placebina with food?")
            onNodeWithText("2. Is Testamol safe at night?").assertExists()
            onNodeWithContentDescription("Close").performClick()
            waitForText("Appointments")

            // The isolation editor shows its dates on the picker buttons.
            seen("Stay home, separate room")
            onNodeWithText("Stay home, separate room").performClick()
            waitForText("Edit instruction")
            onAllNodes(hasContentDescription("From: " + t.dateMedium(LocalDate(2026, 12, 10)))).fetchSemanticsNodes().let { check(it.size == 1) }
            onAllNodes(hasContentDescription("Last day: " + t.dateMedium(LocalDate(2026, 12, 20)), substring = true))
                .fetchSemanticsNodes().let { check(it.size == 1) { "last day picker" } }
            onNodeWithContentDescription("Close").performClick()
            waitForText("Appointments")

            // A new appointment defaults to today and all day.
            seen("Add appointment")
            onNodeWithText("Add appointment").performClick()
            waitForText("New appointment")
            onAllNodes(hasContentDescription("Date: " + t.dateMedium(LocalDate(2026, 12, 14)))).fetchSemanticsNodes().let { check(it.size == 1) }
            onNodeWithText("All day").assertExists()
        }
    }

    @Test fun rendersInSpanish() {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        val services = FakeServices()
        fill(services)
        val t = dtt(services, "es-MX")
        runComposeUiTest {
            show(services, "es-MX")
            waitForText("Follow-up visit")
            onNodeWithText("Citas").assertExists()
            onNodeWithText(t.dateMedium(LocalDate(2026, 12, 18)) + " · " + t.time(LocalTime(9, 30))).assertExists()
            seen("Preguntas para el médico o farmacéutico")
            seen("Can I take Placebina with food?")
            seen("Mostrar al médico")
            seen("Aislamiento")
            seen(t.dateMedium(LocalDate(2026, 12, 10)) + " – " + t.dateMedium(LocalDate(2026, 12, 20)))
            seen("Citas pasadas")
            onNodeWithText("Mostrar al médico").performClick()
            waitForText("1. Can I take Placebina with food?")
            onNodeWithContentDescription("Cerrar").performClick()
            waitForText("Citas")
        }
    }
}
