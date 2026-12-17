package com.hazzatur.dosis.ui.people

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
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
import kotlin.test.assertTrue

/** The one-time "Who are these medicines for?" prompt (plan §6, DECIDED 7, RT C2). Synthetic data only. */
@OptIn(ExperimentalTestApi::class)
class NamePromptUiTest {
    private val saved = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun ComposeUiTest.showPrompt(s: FakeServices) {
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides s) {
                    val settings by s.settings.flow.collectAsState(initial = null)
                    settings?.let { NamePromptHost(it) }
                }
            }
        }
    }

    private fun default(s: FakeServices) = runBlocking { s.repo.person(PersonEntity.DEFAULT_ID)!! }
    private fun promptDone(s: FakeServices) = runBlocking { s.settings.current().personPromptDone }

    @Test fun saveNamesTheDefaultPerson() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        showPrompt(s)
        waitForText("Who are these medicines for?")
        onNodeWithText("Type this person's name", substring = true).assertExists()
        onNodeWithText("you can move them later in Medicines", substring = true).assertExists()
        onNodeWithText("shows on the lock screen", substring = true).assertExists()
        // Not synced: no medicine list.
        onNodeWithText("Testamol").assertDoesNotExist()
        onAllNodes(hasSetTextAction())[0].performTextInput("Persona Uno")
        onNodeWithText("Save").performClick()
        waitForGone("Who are these medicines for?")
        waitUntil(timeoutMillis = 10_000) { default(s).name == "Persona Uno" }
        assertEquals("Persona", default(s).label)
        assertTrue(default(s).colorArgb != null)
        waitUntil(timeoutMillis = 10_000) { promptDone(s) }
    }

    @Test fun laterSetsTheFlagWithoutNaming() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        showPrompt(s)
        waitForText("Who are these medicines for?")
        onNodeWithText("Later").performClick()
        waitForGone("Who are these medicines for?")
        waitUntil(timeoutMillis = 10_000) { promptDone(s) }
        assertEquals("", default(s).name)
    }

    @Test fun freshInstallOrNoMedicinesOrDoneNeverShows() = runComposeUiTest {
        val s = PeopleFixture.services()
        showPrompt(s)
        waitForIdle()
        onNodeWithText("Who are these medicines for?").assertDoesNotExist()
        // The wizard set the flag on a fresh install: medicines arriving later (a joining phone) don't prompt.
        runBlocking { s.settings.setPersonPromptDone(true) }
        PeopleFixture.addMed(s, "Testamol")
        waitForIdle()
        onNodeWithText("Who are these medicines for?").assertDoesNotExist()
    }

    @Test fun neverOverARingingAlarm() = runComposeUiTest {
        val s = PeopleFixture.services()
        PeopleFixture.addMed(s, "Testamol")
        s.reminders.ringing.value = true
        showPrompt(s)
        waitForIdle()
        onNodeWithText("Who are these medicines for?").assertDoesNotExist()
        s.reminders.ringing.value = false
        waitForText("Who are these medicines for?")
    }

    @Test fun syncedDeviceWaitsForTheFullRepullThenListsMedicines() = runComposeUiTest {
        val sync = GatedFakeSyncUi().apply { fullPull = false }
        val s = PeopleFixture.services(sync)
        PeopleFixture.addMed(s, "Testamol")
        PeopleFixture.addMed(s, "Placebina")
        showPrompt(s)
        waitForIdle()
        onNodeWithText("Who are these medicines for?").assertDoesNotExist()
        // The re-pull finished (a successful sync updates the status).
        sync.fullPull = true
        sync.status.value = sync.status.value.copy(lastSuccessAt = 2L)
        waitForText("Who are these medicines for?")
        onNodeWithText("Placebina, Testamol").assertExists()
    }

    @Test fun aNameThatArrivedBySyncIsNotOverwritten() = runBlocking {
        val s = PeopleFixture.services()
        PeopleFixture.nameDefault(s, "Persona Uno", "Uno")
        val wrote = s.nameDefaultPerson(PersonInput("Persona Dos", "Dos", null))
        assertEquals(false, wrote)
        assertEquals("Persona Uno", default(s).name)
    }
}
