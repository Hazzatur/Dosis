package com.hazzatur.dosis.ui.vitals

import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.DateTimeText
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** VitalsScreen with synthetic readings (a fever, a blood pressure) in English and Spanish. */
@OptIn(ExperimentalTestApi::class)
class VitalsScreenUiTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun dtt(services: FakeServices, tag: String): DateTimeText =
        JvmDateTimeText(locale = { Locale.forLanguageTag(tag) }, zone = { java.time.ZoneId.of(services.zone.id) })

    private fun ms(services: FakeServices, day: Int, h: Int, m: Int) =
        LocalDateTime(2026, 12, day, h, m).toInstant(services.zone).toEpochMilliseconds()

    /** Fever 38.6 °C (Dec 13 20:00), 98.6 °F typed in °F (Dec 14 08:00), BP/pulse/SpO₂ after a fever reducer (08:30). */
    private fun fill(s: FakeServices) = runBlocking {
        s.repo.saveVital(s.repo.newVital(ms(s, 13, 20, 0)).copy(temperatureC = 38.6, temperatureEntered = 38.6, temperatureUnit = "C"))
        s.repo.saveVital(s.repo.newVital(ms(s, 14, 8, 0)).copy(temperatureC = Temp.fToC(98.6), temperatureEntered = 98.6, temperatureUnit = "F"))
        s.repo.saveVital(
            s.repo.newVital(ms(s, 14, 8, 30)).copy(systolic = 120, diastolic = 80, pulse = 72, spo2 = 97, afterAntipyretic = true)
        )
    }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Scrolls the lazy list to the node (retrying while the readings load), then checks it exists. */
    private fun ComposeUiTest.seen(matcher: SemanticsMatcher) {
        waitUntil(timeoutMillis = 10_000) {
            runCatching { onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(matcher) }.isSuccess &&
                onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ComposeUiTest.seen(text: String) = seen(hasText(text))

    private fun ComposeUiTest.show(services: FakeServices, tag: String, unit: TempUnit) {
        val settings = AppSettings(tempUnit = unit)
        setContent {
            DosisTheme(settings) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dtt(services, tag)) {
                    VitalsScreen(PaddingValues(), settings)
                }
            }
        }
    }

    @Test fun rendersAndSavesInEnglish() {
        Locale.setDefault(Locale.forLanguageTag("en-US"))
        val services = FakeServices()
        fill(services)
        val text = dtt(services, "en-US")
        runComposeUiTest {
            show(services, "en-US", TempUnit.C)
            seen("38.6 °C  · fever")
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Vitals"))
            onNodeWithText("Vitals").assertExists()
            onNodeWithText("New reading").assertExists()
            onNodeWithText("Temperature °C").assertExists()
            seen(hasContentDescription("38.6 °C, 37.0 °C"))
            seen("37.0 °C")
            seen("BP 120/80 · Pulse 72 · SpO₂ 97% · after fever reducer")
            seen(text.dateMedium(LocalDate(2026, 12, 13)) + " · " + text.time(ms(services, 13, 20, 0)))
            seen("Seek urgent care (911) for trouble breathing, chest pain, confusion, bluish lips, fever that does not come down, or if you feel much worse.")

            // New reading typed with a decimal comma: stored as entered, shown with a dot.
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("New reading"))
            onAllNodes(hasSetTextAction()).onFirst().performTextInput("38,4")
            onNodeWithText("Save").performClick()
            waitUntil(timeoutMillis = 10_000) { runBlocking { services.db.vitals().observeAll().first().size } == 4 }
            val saved = runBlocking { services.db.vitals().observeAll().first() }.first { it.temperatureEntered == 38.4 }
            assertEquals("C", saved.temperatureUnit)
            assertEquals(38.4, saved.temperatureC)
            seen("38.4 °C  · fever")
        }
    }

    @Test fun rendersInSpanishInFahrenheit() {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        val services = FakeServices()
        fill(services)
        val text = dtt(services, "es-MX")
        runComposeUiTest {
            show(services, "es-MX", TempUnit.F)
            seen("101.5 °F  · fiebre")
            onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Signos"))
            onNodeWithText("Signos").assertExists()
            onNodeWithText("Nueva medición").assertExists()
            onNodeWithText("Temperatura °F").assertExists()
            seen(hasContentDescription("101.5 °F, 98.6 °F"))
            seen("98.6 °F")
            seen("Presión 120/80 · Pulso 72 · SpO₂ 97% · tras antipirético")
            seen(text.dateMedium(LocalDate(2026, 12, 14)) + " · " + text.time(ms(services, 14, 8, 30)))
            seen("Busca atención urgente (911) si tienes dificultad para respirar, dolor de pecho, confusión, labios morados, fiebre que no baja, o si te sientes mucho peor.")
        }
    }
}
