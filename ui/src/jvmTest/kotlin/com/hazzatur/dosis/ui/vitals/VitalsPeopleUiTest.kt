package com.hazzatur.dosis.ui.vitals

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.report.LocalPersonPicker
import com.hazzatur.dosis.ui.report.TestPeople
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Vitals per person (plan v0.7 §6): chips without "Everyone" (only with 2+ people), one person's readings at a time,
 * a new reading goes to the chosen person and the card names them; readings of an unknown person under "?".
 */
@OptIn(ExperimentalTestApi::class)
class VitalsPeopleUiTest {
    private val saved = Locale.getDefault()
    private val services = FakeServices()

    @AfterTest fun restore() {
        services.db.close()
        Locale.setDefault(saved)
    }

    private fun ms(day: Int, h: Int) = LocalDateTime(2026, 12, day, h, 0).toInstant(services.zone).toEpochMilliseconds()

    private fun reading(id: String, personId: String, c: Double, day: Int) =
        VitalEntity(id = id, takenAt = ms(day, 8), temperatureC = c, temperatureEntered = c, temperatureUnit = "C", updatedAt = 1, updatedBy = "t", personId = personId)

    private fun ComposeUiTest.show(settings: AppSettings) {
        val locale = Locale.forLanguageTag("en-US")
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { java.time.ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(settings) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dt, LocalPersonPicker provides TestPeople.picker) {
                    VitalsScreen(PaddingValues(), settings)
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    @Test fun onePersonsReadingsAtATimeAndNewReadingsGoToThatPerson() = runComposeUiTest {
        val ids = runBlocking {
            val ids = TestPeople.household(services, "Persona Dos" to "Dos")
            services.db.vitals().upsert(reading("u1", ids[0], 36.4, 12), reading("d1", ids[1], 39.3, 13))
            ids
        }
        // The view filter selects Dos: the first person shown (a single-item screen; the card names the person).
        show(AppSettings(viewFilter = ViewFilter.Person(ids[1]).encode()))
        waitFor("New reading · Dos")
        waitFor("39.3 °C  · fever")
        onNodeWithText("36.4 °C").assertDoesNotExist()
        onNodeWithText("pick:Everyone").assertDoesNotExist()

        onNodeWithText("pick:Persona Uno").performClick()
        waitFor("New reading · Uno")
        waitFor("36.4 °C")
        waitGone("39.3 °C  · fever")

        onAllNodes(hasSetTextAction()).onFirst().performTextInput("37.2")
        onNodeWithText("Save").performClick()
        waitUntil(timeoutMillis = 10_000) { runBlocking { services.db.vitals().observeAll().first().size } == 3 }
        val saved = runBlocking { services.db.vitals().observeAll().first() }.first { it.id != "u1" && it.id != "d1" }
        assertEquals(ids[0], saved.personId)
    }

    @Test fun readingsOfAnUnknownPersonShowUnderAQuestionMark() = runComposeUiTest {
        runBlocking { services.db.vitals().upsert(reading("u1", "person-default", 36.4, 12), reading("g1", "person-ghost", 37.7, 13)) }
        show(AppSettings())
        waitFor("?")
        waitFor("36.4 °C")
        onNodeWithText("37.7 °C").assertDoesNotExist()
        onNodeWithText("?").performClick()
        waitFor("37.7 °C")
        // Nothing new is added under "?".
        waitGone("New reading")
    }

    @Test fun onePersonHasNoChips() = runComposeUiTest {
        runBlocking { services.db.vitals().upsert(reading("u1", "person-default", 36.4, 12)) }
        show(AppSettings())
        waitFor("36.4 °C")
        onNodeWithText("New reading").assertExists()
        onNodeWithText("pick:", substring = true).assertDoesNotExist()
        onAllNodes(hasText("?")).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }
}
