package com.hazzatur.dosis.ui.root

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.DosisRoot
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

/** DosisRoot's v0.7 parts: People in Settings (platform slots kept), import "whose", the naming prompt. Synthetic data. */
@OptIn(ExperimentalTestApi::class)
class DosisRootPeopleUiTest {
    private val saved = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    private object PlatformSlots : SettingsSlots {
        @Composable override fun AfterAppearance() { Text("Platform section") }
        @Composable override fun SoundRows(settings: AppSettings) { Text("Platform sound") }
    }

    private val rx = """
        { "prescription": { "title": "Receta Prueba" },
          "medications": [ { "name": "Testamol", "strength": "75 mg", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14",
            "times": ["08:00"] }, "end": { "type": "count", "count": 5 }, "zoneId": "America/Mexico_City" } } ] }
    """.trimIndent()

    private fun ComposeUiTest.showRoot(s: FakeServices, seed: String? = null) {
        setContent {
            CompositionLocalProvider(LocalServices provides s, LocalSettingsSlots provides PlatformSlots) {
                val settings by s.settings.flow.collectAsState(initial = null)
                settings?.let { st -> DosisTheme(st) { DosisRoot(st, bundledSeed = seed) } }
            }
        }
    }

    private fun ComposeUiTest.openSettings() {
        waitForText("Settings")
        onAllNodes(hasText("Settings") and hasClickAction())[0].performClick()
    }

    /** A chip inside the "whose" dialog (Settings' People section shows the same names). */
    private fun ComposeUiTest.pick(name: String) {
        onNode(hasText(name) and hasAnyAncestor(isDialog())).performClick()
    }

    private fun ComposeUiTest.loadSeed() {
        waitForText("Load bundled prescription")
        // Scrolled into view it can sit under the bottom bar: click through semantics, not coordinates.
        onNodeWithText("Load bundled prescription").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun settingsShowsPeopleAndKeepsThePlatformSlots() = runComposeUiTest {
        val s = PeopleFixture.services()
        runBlocking { s.settings.setPersonPromptDone(true) }
        showRoot(s)
        openSettings()
        waitForText("People")
        onNodeWithText("Person 1").assertExists()
        onNodeWithText("Platform section").assertExists()
        onNodeWithText("Platform sound").performScrollTo().assertExists()
        onNodeWithText("Add person").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        // Opens People with the add form (no gates: nothing to name, no sync).
        waitForText("Short label")
    }

    @Test fun importWithTwoPeopleAsksWhoseWithoutPreselection() = runComposeUiTest {
        val s = PeopleFixture.services()
        runBlocking { s.settings.setPersonPromptDone(true) }
        PeopleFixture.nameDefault(s)
        val dos = PeopleFixture.addPerson(s)
        showRoot(s, rx)
        openSettings()
        loadSeed()
        waitForText("Whose prescription is this?")
        onNodeWithText("New person…").assertExists()
        onNodeWithText("Import").assertIsNotEnabled()
        pick("Persona Uno")
        onNodeWithText("Import").assertIsEnabled().performClick()
        waitForGone("Whose prescription is this?")
        waitUntil(timeoutMillis = 10_000) { runBlocking { s.db.medications().all() }.isNotEmpty() }
        assertEquals(listOf(PersonEntity.DEFAULT_ID), runBlocking { s.db.medications().all() }.map { it.personId })

        // The same file again for Uno: nothing written, an info line.
        openSettings()
        loadSeed()
        waitForText("Whose prescription is this?")
        pick("Persona Uno")
        onNodeWithText("Import").performClick()
        waitForText("This prescription is already in Dosis for Persona Uno.")
        onNodeWithText("OK").performClick()
        assertEquals(1, runBlocking { s.db.medications().all() }.size)

        // For Dos: a separate course, and it says so.
        loadSeed()
        waitForText("Whose prescription is this?")
        pick("Persona Dos")
        onNodeWithText("Import").performClick()
        waitForText("This prescription is also in Dosis for Persona Uno. It was added for Persona Dos as a separate course.")
        assertEquals(setOf(dos.id, PersonEntity.DEFAULT_ID), runBlocking { s.db.medications().all() }.map { it.personId }.toSet())
    }

    @Test fun importWithOnePersonGoesStraightIn() = runComposeUiTest {
        val s = PeopleFixture.services()
        runBlocking { s.settings.setPersonPromptDone(true) }
        showRoot(s, rx)
        openSettings()
        loadSeed()
        waitUntil(timeoutMillis = 10_000) { runBlocking { s.db.medications().all() }.isNotEmpty() }
        onNodeWithText("Whose prescription is this?").assertDoesNotExist()
        assertEquals(listOf(PersonEntity.DEFAULT_ID), runBlocking { s.db.medications().all() }.map { it.personId })
    }

    @Test fun theNamingPromptAppearsOverTheApp() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        showRoot(s)
        waitForText("Who are these medicines for?")
    }
}
