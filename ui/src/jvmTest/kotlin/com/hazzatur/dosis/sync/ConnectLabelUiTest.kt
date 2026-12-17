package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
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

/**
 * v0.8 item 5: the connect dialog shows and edits the short label of the person it re-keys (AU20–22, RT M1).
 * Synthetic people and medicines only.
 */
@OptIn(ExperimentalTestApi::class)
class ConnectLabelUiTest {
    private val saved = Locale.getDefault()
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun restore() {
        opened.forEach { it.db.close() }
        Locale.setDefault(saved)
    }

    /** A never-synced device whose default person owns a medicine, so Connect asks whose medicines they are. */
    private fun device(sync: PeopleFakeSyncUi, name: String = "", label: String = ""): FakeServices = FakeServices(sync = sync).also { f ->
        opened += f
        runBlocking {
            f.repo.importPrescription(PrescriptionFile.parse(RingSwitchesUiTest.RX))
            if (name.isNotEmpty() || label.isNotEmpty()) f.repo.savePerson(PersonEntity.DEFAULT.copy(name = name, label = label))
        }
    }

    private fun ComposeUiTest.show(f: FakeServices) {
        Locale.setDefault(Locale.US)
        val dt = JvmDateTimeText(locale = { Locale.US }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides f, LocalDateTimeText provides dt) { Column { SyncSection() } }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.openConfirm() {
        waitFor("Connect…")
        onNodeWithText("Connect…").performClick()
        waitFor("Connect a sync server")
        onNodeWithText("Server address").performTextReplacement("https://sync.example.org")
        onNodeWithText("Token").performTextReplacement("dsk_synthetic1")
        onNodeWithText("Next").performClick()
        waitFor("Whose medicines are on this device?")
    }

    /** The text typed in the field (not its placeholder). */
    private fun ComposeUiTest.fieldValue(label: String): String =
        onNodeWithText(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun ComposeUiTest.connectAndGetPerson(f: FakeServices, sync: PeopleFakeSyncUi): PersonEntity {
        val before = runBlocking { f.repo.everyone() }.map { it.id }.toSet()
        onNodeWithText("Save copy and connect").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 15_000) { sync.connects == 1 }
        // The re-keyed person is the one new row.
        return runBlocking { f.repo.everyone() }.single { it.id !in before }
    }

    @Test fun theSuggestedLabelShowsAndAnEditedOneIsSaved() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        val f = device(sync)
        show(f)
        openConfirm()
        onNodeWithText("Name").performTextReplacement("Persona Uno")
        waitUntil(timeoutMillis = 5_000) { fieldValue("Short label") == "Persona" }
        waitFor("Shown on reminders, the lock screen and the widget. Use an initial for more privacy.")
        onNodeWithText("Short label").performScrollTo().performTextReplacement("Uno")
        val p = connectAndGetPerson(f, sync)
        assertEquals("Persona Uno", p.name)
        assertEquals("Uno", p.label)
    }

    @Test fun aTakenLabelDisablesConnectAndABlankOneUsesTheSuggestion() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        val f = device(sync)
        runBlocking { f.repo.addPerson("Persona Dos", "Dos") }
        show(f)
        openConfirm()
        onNodeWithText("Name").performTextReplacement("Persona Uno")
        onNodeWithText("Short label").performScrollTo().performTextReplacement("dos")
        waitFor("Another person already uses this label.")
        onNodeWithText("Save copy and connect").assertIsNotEnabled()
        // Blank never blocks: the suggestion is the placeholder and what gets saved.
        onNodeWithText("Short label").performTextReplacement("")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Another person already uses this label.").fetchSemanticsNodes().isEmpty() }
        assertEquals("", fieldValue("Short label"))
        // (The suggestion is the field's placeholder; M3 draws it without semantics, so only what is saved is checked.)
        val p = connectAndGetPerson(f, sync)
        assertEquals("Persona", p.label)
    }

    @Test fun aLabelThatCameFromTheNameFollowsANewName() = runComposeUiTest {
        // AU22 / RT M1: "Persona" is just the suggestion for "Persona Uno", so it isn't kept for someone else's name.
        val sync = PeopleFakeSyncUi(connectedAt = null)
        val f = device(sync, name = "Persona Uno", label = "Persona")
        show(f)
        openConfirm()
        waitUntil(timeoutMillis = 5_000) { fieldValue("Short label") == "Persona" }
        onNodeWithText("Name").performTextReplacement("Otra Persona")
        waitUntil(timeoutMillis = 5_000) { fieldValue("Short label") == "Otra" }
        assertEquals("Otra", connectAndGetPerson(f, sync).label)
    }

    @Test fun aChosenLabelStaysVisibleAndEditable() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        val f = device(sync, name = "Persona Uno", label = "Uno")
        show(f)
        openConfirm()
        waitUntil(timeoutMillis = 5_000) { fieldValue("Short label") == "Uno" }
        onNodeWithText("Name").performTextReplacement("Otra Persona")
        waitForIdle()
        assertEquals("Uno", fieldValue("Short label"), "chosen by the user: kept, and in plain sight")
        assertEquals("Uno", connectAndGetPerson(f, sync).label)
    }
}
