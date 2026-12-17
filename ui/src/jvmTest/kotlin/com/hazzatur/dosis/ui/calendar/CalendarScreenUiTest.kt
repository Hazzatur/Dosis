package com.hazzatur.dosis.ui.calendar

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.calendar.CalendarFixture.date
import com.hazzatur.dosis.ui.text.DateTimeText
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.datetime.DayOfWeek
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** CalendarScreen in every mode with synthetic doses (FakeServices, fixed "now" Mon 2026-12-14). */
@OptIn(ExperimentalTestApi::class)
class CalendarScreenUiTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun dtt(tag: String): DateTimeText = JvmDateTimeText(locale = { Locale.forLanguageTag(tag) }, zone = { CalendarFixture.zone.let { java.time.ZoneId.of(it.id) } })

    @Test fun everyModeRendersInEnglish() {
        Locale.setDefault(Locale.forLanguageTag("en-US"))
        val services = FakeServices()
        CalendarFixture.fill(services)
        runComposeUiTest {
            setContent {
                DosisTheme(AppSettings()) {
                    CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dtt("en-US")) {
                        // Default ViewModel, as MainActivity gets it.
                        CalendarScreen(PaddingValues())
                    }
                }
            }
            // Week (default): Sunday-first in en-US.
            waitForText("Dec 13, 2026 – Dec 19, 2026")
            onNodeWithText("Testamol").assertExists()
            onNodeWithText("Sun").assertExists()
            onNodeWithText("All taken").assertExists()
            onNodeWithText("As needed").assertExists()
            onAllNodesWithContentDescription("1 as-needed dose").fetchSemanticsNodes().let { check(it.isNotEmpty()) }

            onNodeWithText("Month").performClick()
            waitForText("December 2026")
            // Dec 13: 1 of 2 taken + 1 as-needed log, read out without colour.
            onAllNodesWithContentDescription("Day 13: 1 of 2 doses taken, 1 as-needed dose").fetchSemanticsNodes().let { check(it.size == 1) }
            onAllNodesWithText("1/2").fetchSemanticsNodes().let { check(it.isNotEmpty()) }

            onNodeWithText("Year").performClick()
            waitForText("Dec")
            onNodeWithText("2026").assertExists()
            onNodeWithText("Jan").assertExists()

            onNodeWithText("Day").performClick()
            waitForText("Monday, December 14, 2026")
            // 08:00 taken + 20:00 upcoming.
            check(onAllNodesWithText("Testamol").fetchSemanticsNodes().size == 2)
            check(onAllNodesWithText("1 tablet").fetchSemanticsNodes().size == 2)
            onAllNodesWithContentDescription("Taken").fetchSemanticsNodes().let { check(it.size == 1) }
            onNodeWithText("Go to today").assertExists()
            onAllNodesWithContentDescription("Next").fetchSemanticsNodes().let { check(it.size == 1) }
        }
    }

    @Test fun everyModeRendersInSpanish() {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        val services = FakeServices()
        CalendarFixture.fill(services)
        runComposeUiTest {
            setContent {
                DosisTheme(AppSettings()) {
                    CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dtt("es-MX")) {
                        CalendarScreen(PaddingValues())
                    }
                }
            }
            waitForText("Testamol")
            onNodeWithText("Semana").assertExists()
            onNodeWithText("Todas tomadas").assertExists()
            onNodeWithText("Mes").performClick()
            waitForText("Diciembre 2026")
            onAllNodesWithContentDescription("Día 13: 1 de 2 dosis tomadas, 1 dosis (si es necesario)").fetchSemanticsNodes().let { check(it.size == 1) }
            onNodeWithText("Año").performClick()
            waitForText("Dic")
            onNodeWithText("Día").performClick()
            waitForText("Lunes", substring = true)
            onNodeWithText("Ir a hoy").assertExists()
        }
    }

    @Test fun languageChangeMovesTheWeekStartLive() {
        Locale.setDefault(Locale.forLanguageTag("en-US"))
        val services = FakeServices()
        CalendarFixture.fill(services)
        val vm = CalendarViewModel(services, DayOfWeek.SUNDAY)
        var text by mutableStateOf(dtt("en-US"))
        runComposeUiTest {
            setContent {
                DosisTheme(AppSettings()) {
                    CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides text) {
                        CalendarScreen(PaddingValues(), vm)
                    }
                }
            }
            waitForText("Dec 13, 2026 – Dec 19, 2026")
            text = dtt("es-ES")
            waitUntil(timeoutMillis = 10_000) { vm.data.value?.from == date(14) }
            assertEquals(DayOfWeek.MONDAY, vm.data.value?.weekStart)
            waitForText("lun")
            text = dtt("es-MX")
            waitUntil(timeoutMillis = 10_000) { vm.data.value?.from == date(13) }
        }
    }
}
