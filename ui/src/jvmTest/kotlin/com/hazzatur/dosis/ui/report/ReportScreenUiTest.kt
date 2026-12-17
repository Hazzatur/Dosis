package com.hazzatur.dosis.ui.report

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.ShareSheet
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ReportDialog with FakeServices (in-memory Room seeded with the synthetic fixture), English and Spanish UI. */
@OptIn(ExperimentalTestApi::class)
class ReportScreenUiTest {
    private val saved = Locale.getDefault()
    private val services = FakeServices()

    @AfterTest fun restore() {
        services.db.close()
        Locale.setDefault(saved)
    }

    /** Records what the report hands to the platform (desktop/web flavour: no share sheet, files are saved). */
    private class RecordingSheet : ShareSheet {
        val files = mutableListOf<Triple<String, String, String>>()
        override val canShare: Boolean get() = false
        override fun shareText(text: String, chooserTitle: String) { files += Triple("text", "text/plain", text) }
        override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) {
            files += Triple(name, mimeType, bytes.decodeToString())
        }
    }

    private fun ComposeUiTest.show(locale: Locale, sheet: ShareSheet) {
        Locale.setDefault(locale)
        runBlocking { ReportFixture.seed(services.db, ReportFixture.full()) }
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(
                    LocalServices provides services,
                    LocalDateTimeText provides dt,
                    LocalReportShareSheet provides sheet,
                ) { ReportDialog(onDismiss = {}) }
            }
        }
    }

    private fun ComposeUiTest.click(label: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
    }

    private fun ComposeUiTest.awaitFiles(sheet: RecordingSheet, n: Int) = waitUntil(timeoutMillis = 10_000) { sheet.files.size >= n }

    @Test fun spanishUiDefaultsToASpanishReportAndSwitchesToEnglish() = runComposeUiTest {
        val sheet = RecordingSheet()
        show(Locale.forLanguageTag("es-MX"), sheet)
        onNodeWithText("Reporte para el médico").assertExists()
        click("Guardar como texto")
        onNodeWithText("Español").assertIsSelected()
        onNodeWithText("English").assertIsNotSelected()
        onNodeWithText("Este tratamiento").assertIsSelected() // the active course (Testamol) started on Dec 8
        onNodeWithText("Guardar PDF").assertDoesNotExist() // no PDF writer on desktop/web yet
        awaitFiles(sheet, 1)
        val (name, mime, text) = sheet.files[0]
        assertEquals("dosis-report-2026-12-14.txt", name)
        assertEquals("text/plain", mime)
        assertTrue(text.startsWith("Resumen de Dosis, 08/12/2026 al 14/12/2026\n"), text.lineSequence().first())
        assertTrue("Testamol: programadas 19 · a tiempo 13" in text)

        onNodeWithText("English").performScrollTo().performClick()
        onNodeWithText("English").assertIsSelected()
        click("Guardar como texto")
        awaitFiles(sheet, 2)
        assertTrue(sheet.files[1].third.startsWith("Dosis summary, Dec 8, 2026 to Dec 14, 2026\n"), sheet.files[1].third.lineSequence().first())

        click("Guardar dosis en CSV")
        awaitFiles(sheet, 3)
        assertEquals("dosis-doses-2026-12-14.csv", sheet.files[2].first)
        assertTrue(sheet.files[2].third.startsWith("﻿medication,strength,planned,status"))
    }

    @Test fun englishUiDefaultsToAnEnglishReportAndSwitchesToSpanish() = runComposeUiTest {
        val sheet = RecordingSheet()
        show(Locale.forLanguageTag("en-US"), sheet)
        onNodeWithText("Doctor report").assertExists()
        click("Last 7 days")
        click("Save as text")
        onNodeWithText("English").assertIsSelected()
        awaitFiles(sheet, 1)
        assertTrue(sheet.files[0].third.startsWith("Dosis summary, Dec 8, 2026 to Dec 14, 2026\n"), sheet.files[0].third.lineSequence().first())

        onNodeWithText("Español").performScrollTo().performClick()
        click("Save as text")
        awaitFiles(sheet, 2)
        assertTrue(sheet.files[1].third.startsWith("Resumen de Dosis, 08/12/2026 al 14/12/2026\n"))
        // The UI itself stays in English.
        onNodeWithText("Report language").assertExists()
    }

    @Test fun emptyDatabaseShowsNothingRecorded() = runComposeUiTest {
        val sheet = RecordingSheet()
        Locale.setDefault(Locale.forLanguageTag("en-US"))
        val dt = JvmDateTimeText(locale = { Locale.forLanguageTag("en-US") }, zone = { ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dt, LocalReportShareSheet provides sheet) {
                    ReportDialog(onDismiss = {})
                }
            }
        }
        click("Save doses as CSV")
        awaitFiles(sheet, 1)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Nothing was recorded in these dates.")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("This course").assertDoesNotExist()
    }
}
