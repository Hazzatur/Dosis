package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Settings → Sync with people (plan §6, UX 2.6): per-person ring switches with their confirm dialogs, the v0.6 look
 * for one-person households, and the connect dialog's people steps (re-key name, collision refusal, plan §4.7 / Q2).
 * Synthetic people and medicines only.
 */
@OptIn(ExperimentalTestApi::class)
class RingSwitchesUiTest {
    private val saved = Locale.getDefault()
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun restore() {
        opened.forEach { it.db.close() }
        Locale.setDefault(saved)
    }

    private fun services(sync: PeopleFakeSyncUi) = FakeServices(sync = sync).also { opened += it }

    private fun ComposeUiTest.show(f: FakeServices, locale: Locale = Locale.US, content: @Composable () -> Unit = { Column { SyncSection() } }) {
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides f, LocalDateTimeText provides dt) { content() }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.absent(text: String) = assertEquals(0, onAllNodesWithText(text).fetchSemanticsNodes().size, text)

    private fun FakeServices.twoPeople(): String = runBlocking {
        repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
        repo.addPerson("Persona Dos", "Dos").id
    }

    @Test fun onePersonHouseholdLooksLikeV06() = runComposeUiTest {
        val f = services(PeopleFakeSyncUi(connectedAt = NOW))
        runBlocking { f.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno")) }
        show(f)
        waitFor("Reminders on this device")
        absent("Ring for")
        absent("Persona Uno")
    }

    @Test fun mutingAPersonAsksThenMutesAndReplans() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = NOW)
        val f = services(sync)
        val dos = f.twoPeople()
        show(f)
        waitFor("Ring for")
        waitFor("Persona Dos")
        onNodeWithText("Persona Dos").performClick()
        waitFor("Stop ringing for Persona Dos on this device?")
        // The safe choice changes nothing.
        onNodeWithText("Keep ringing").performClick()
        waitForIdle()
        assertTrue(runBlocking { f.settings.current().ringMutedPeople }.isEmpty())
        onNodeWithText("Persona Dos").performClick()
        waitFor("Don't ring for Persona Dos here")
        onNodeWithText("Don't ring for Persona Dos here").performClick()
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current().ringMutedPeople } == setOf(dos) }
        waitUntil(timeoutMillis = 5_000) { f.reminders.reconciles >= 1 }
        waitFor("Doesn't ring here")
        // Turning off the last person who still rings = v0.6's "Stop ringing on this device?" (master off), not a mute.
        onNodeWithText("Persona Uno").performClick()
        waitFor("Stop ringing on this device?")
        onNodeWithText("Don't ring here").performClick()
        waitUntil(timeoutMillis = 5_000) { sync.masterOff == 1 }
        assertEquals(setOf(dos), runBlocking { f.settings.current().ringMutedPeople })
        // Back on: one tap, no dialog.
        onNodeWithText("Persona Dos").performClick()
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current().ringMutedPeople }.isEmpty() }
    }

    @Test fun spanishSwitchesAndStaleLine() = runComposeUiTest {
        // Last good sync 2 days ago: stale, and someone is muted → "rings for everyone".
        val sync = PeopleFakeSyncUi(connectedAt = NOW - 2 * 24 * 60 * 60_000L)
        val f = services(sync)
        val dos = f.twoPeople()
        runBlocking { f.settings.setRingMuted(dos, true) }
        show(f, Locale.forLanguageTag("es-MX"))
        waitFor("Sonar para")
        waitFor("No suena aquí")
        waitFor("La sincronización no funciona ahora, así que este dispositivo suena para todos hasta que vuelva a sincronizar.")
        absent("La sincronización no funciona ahora, así que este dispositivo suena de todos modos hasta que vuelva a sincronizar.")
    }

    @Test fun newPersonNoticeAndNobodyBanner() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = NOW)
        val f = services(sync)
        runBlocking {
            // v0.8: this device's baseline was taken before Persona Dos arrived (item 6).
            f.settings.learnBaseline(emptySet())
            f.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
            // Added on another phone (arrived by sync): announced once.
            f.repo.applyRemote(listOf(com.hazzatur.dosis.shared.sync.SyncCodec.encode(
                PersonEntity("person-dos", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 1_000, updatedBy = "other-phone", dirty = false),
            )))
        }
        show(f) { Column { RingBanners() } }
        waitFor("Persona Dos was added on another device. This device rings for this person too.")
        assertTrue(PersonEntity.DEFAULT_ID in runBlocking { f.settings.current().knownPeople }, "made here: learned quietly")
        onNodeWithText("OK").performClick()
        waitUntil(timeoutMillis = 5_000) { "person-dos" in runBlocking { f.settings.current().knownPeople } }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Persona Dos", substring = true).fetchSemanticsNodes().isEmpty() }
        // Everyone muted with the master on: RT H8 banner; Turn on rings for everyone again.
        runBlocking {
            f.settings.setRingMuted(PersonEntity.DEFAULT_ID, true)
            f.settings.setRingMuted("person-dos", true)
        }
        waitFor("This device won't ring for anyone.")
        onNodeWithText("Turn on").performClick()
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current().ringMutedPeople }.isEmpty() }
    }

    @Test fun upgradedDeviceWaitsForTheFullPullThenLearnsEveryoneSilently() = runComposeUiTest {
        // Item 6: a v0.6 phone upgraded to 0.8, synced, its household already here, the full pull not done yet.
        val sync = PeopleFakeSyncUi(connectedAt = NOW - 60_000)
        sync.fullPull = false
        val f = services(sync)
        runBlocking {
            f.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
            f.repo.applyRemote(listOf(com.hazzatur.dosis.shared.sync.SyncCodec.encode(
                PersonEntity("person-dos", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 1_000, updatedBy = "other-phone", dirty = false),
            )))
            f.settings.setRingMuted("person-dos", true)
        }
        show(f) { Column { RingBanners(); SyncSection() } }
        waitFor("Ring for")
        waitForIdle()
        val waiting = runBlocking { f.settings.current() }
        assertFalse(waiting.knownPeopleBaseline, "no baseline before the full pull")
        assertTrue(waiting.knownPeople.isEmpty(), "nothing learned while waiting")
        absent("Persona Dos was added on another device. This device rings for this person too.")
        // The run that finishes the full pull ends: lastSuccessAt moves, the flag is re-read.
        sync.fullPull = true
        sync.status.value = sync.status.value.copy(lastSuccessAt = NOW)
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current() }.knownPeopleBaseline }
        val after = runBlocking { f.settings.current() }
        assertEquals(setOf(PersonEntity.DEFAULT_ID, "person-dos"), after.knownPeople)
        assertEquals(setOf("person-dos"), after.ringMutedPeople, "learning never touches muting (RT M2)")
        waitForIdle()
        absent("Persona Dos was added on another device. This device rings for this person too.")
    }

    @Test fun authFailedNeverTakesTheBaseline() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = NOW)
        sync.status.value = sync.status.value.copy(state = SyncUiState.AUTH_FAILED)
        val f = services(sync)
        runBlocking {
            f.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
            f.repo.addPerson("Persona Dos", "Dos")
        }
        show(f) { Column { RingBanners(); SyncSection() } }
        waitFor("Ring for")
        waitForIdle()
        val s = runBlocking { f.settings.current() }
        assertFalse(s.knownPeopleBaseline)
        assertTrue(s.knownPeople.isEmpty())
        // The token works again (same lastSuccessAt): now the baseline is taken, so AUTH_FAILED was what held it.
        sync.status.value = sync.status.value.copy(state = SyncUiState.OK)
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current() }.knownPeopleBaseline }
    }

    @Test fun standaloneDeviceTakesTheBaselineAtOnce() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        sync.fullPull = false
        val f = services(sync)
        runBlocking { f.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno")) }
        show(f) { Column { RingBanners() } }
        waitUntil(timeoutMillis = 5_000) { runBlocking { f.settings.current() }.knownPeopleBaseline }
        assertEquals(setOf(PersonEntity.DEFAULT_ID), runBlocking { f.settings.current() }.knownPeople)
    }

    @Test fun connectAsksWhoseMedicinesAndRefusesACollision() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        sync.probe = setOf("medication/x")
        val f = services(sync)
        runBlocking { f.repo.importPrescription(PrescriptionFile.parse(RX)) }
        show(f)
        openConfirm()
        waitFor("Whose medicines are on this device?")
        onNodeWithText("Save copy and connect").assertIsNotEnabled()
        onNodeWithText("Name").performTextInput("Persona Dos")
        onNodeWithText("Save copy and connect").assertIsEnabled().performClick()
        waitFor("This device has a prescription that is already on the server. Restore it from a backup into a person instead.")
        assertEquals(0, sync.connects, "refused before anything was saved or uploaded")
        assertTrue(runBlocking { f.repo.db.medications().all() }.all { it.personId == PersonEntity.DEFAULT_ID }, "nothing re-keyed")
    }

    @Test fun connectReKeysTheLocalPersonBeforeTheFirstUpload() = runComposeUiTest {
        val sync = PeopleFakeSyncUi(connectedAt = null)
        val f = services(sync)
        runBlocking { f.repo.importPrescription(PrescriptionFile.parse(RX)) }
        sync.onConnect = {
            // At the first upload the medicines already belong to the new, named person.
            val meds = runBlocking { f.repo.db.medications().all() }
            sync.personAtConnect = meds.map { it.personId }.distinct().single()
        }
        show(f)
        openConfirm()
        waitFor("Whose medicines are on this device?")
        onNodeWithText("Name").performTextInput("Persona Dos")
        onNodeWithText("Save copy and connect").performClick()
        waitUntil(timeoutMillis = 15_000) { sync.connects == 1 }
        val id = sync.personAtConnect!!
        assertTrue(id.startsWith("person-") && id != PersonEntity.DEFAULT_ID)
        assertEquals("Persona Dos", runBlocking { f.repo.person(id)?.name })
        assertFalse(runBlocking { f.repo.person(PersonEntity.DEFAULT_ID)!!.name }.isNotBlank(), "the default row is blank again")
        assertEquals(1, sync.probes, "probed first")
    }

    private fun ComposeUiTest.openConfirm() {
        waitFor("Connect…")
        onNodeWithText("Connect…").performClick()
        waitFor("Connect a sync server")
        onNodeWithText("Server address").performTextInput("https://sync.example.org")
        onNodeWithText("Token").performTextInput("dsk_synthetic1")
        onNodeWithText("Next").performClick()
        waitFor("Merge data with the server?")
    }

    companion object {
        /** FakeServices' fixed clock. */
        val NOW = java.time.Instant.parse("2026-12-14T15:00:00Z").toEpochMilli()

        val RX = """
            {
              "prescription": { "title": "Synthetic" },
              "medications": [
                { "name": "Testamol", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 2 }, "zoneId": "America/Mexico_City" } }
              ]
            }
        """.trimIndent()
    }
}

/** A sync engine without network, with the v0.7 people extras. [connectedAt] null = not configured yet. */
internal class PeopleFakeSyncUi(connectedAt: Long?) : SyncUi, PeopleSync {
    override val status = MutableStateFlow(
        if (connectedAt == null) SyncUiStatus()
        else SyncUiStatus(state = SyncUiState.OK, lastSuccessAt = connectedAt, serverHost = "sync.example.org"),
    )
    var probe: Set<String>? = emptySet()
    var probes = 0
    var connects = 0
    var masterOff = 0
    var onConnect: () -> Unit = {}
    var personAtConnect: String? = null

    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult =
        SyncTestResult.Ok("https://sync.example.org", "sync.example.org", "0.7.0", 0)
    override suspend fun preflight(url: String, token: String) = SyncPreflight(1, 0, null)
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? {
        connects++
        onConnect()
        return SyncUiState.OK
    }
    override suspend fun syncNow(): SyncUiState = status.value.state
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = SyncUiState.OK
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = SyncDisconnectResult.Done(null)
    override suspend fun setRemindersOnThisDevice(on: Boolean) {
        if (!on) masterOff++
    }
    override suspend fun isConnected(): Boolean = status.value.configured
    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}

    override suspend fun checkPeopleSupport(): PeopleSupport = PeopleSupport.SUPPORTED
    /** What [fullPullV7Done] answers while configured (always true when not, like the real controllers). */
    var fullPull = true
    override suspend fun fullPullV7Done(): Boolean = !status.value.configured || fullPull
    override val oldServer = MutableStateFlow(false)
    override suspend fun probeCollisions(url: String, token: String): Set<String>? {
        probes++
        return probe
    }
}
