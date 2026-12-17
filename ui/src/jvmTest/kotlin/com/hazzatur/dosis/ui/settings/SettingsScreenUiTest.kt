package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * SettingsScreen (with DataExtras and SyncSection) rendered with FakeServices, en and es-MX, without sync and with a
 * fake [SyncUi]. The restore preview is opened from a safety copy holding a synthetic backup; "Replace all data…"
 * must be disabled while a reminder rings and while sync is connected. Synthetic data only.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsScreenUiTest {
    private val saved = Locale.getDefault()
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun restore() {
        opened.forEach { it.db.close() }
        Locale.setDefault(saved)
    }

    private val backup = Backup(
        exportedAt = 1_797_000_000_000L, // 2026-12-12
        prescriptions = emptyList(),
        medications = listOf(
            MedicationEntity(id = "m1", name = "Testamol", strength = "500 mg", scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x"),
            MedicationEntity(id = "m2", name = "Placebina", scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x"),
        ),
        doses = emptyList(), vitals = emptyList(), instructions = emptyList(), appointments = emptyList(),
    )

    private fun services(sync: SyncUi? = null) = FakeServices(sync = sync).also { f ->
        opened += f
        f.safetyCopies.copies.add(SafetyCopy(id = "copy-1", at = 1_797_000_000_000L, reason = "pre-restore") to backup)
    }

    private fun ComposeUiTest.show(f: FakeServices, locale: Locale, content: @Composable () -> Unit = { Screen() }) {
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides f, LocalDateTimeText provides dt) { content() }
            }
        }
    }

    @Composable
    private fun Screen() = SettingsScreen(PaddingValues(), onImport = {}, onLoadBundled = null, onExport = {}, onRunSetup = {})

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty() }

    private fun ComposeUiTest.openPreview(copies: String, restoreCopy: String, title: String) {
        waitFor(copies)
        onNodeWithText(copies).performScrollTo().performClick()
        waitFor(restoreCopy)
        onNodeWithText(restoreCopy).performScrollTo().performClick()
        waitFor(title)
    }

    @Test fun english_without_sync_replace_blocked_while_ringing() = runComposeUiTest {
        val f = services(sync = null)
        f.reminders.next = 1_797_350_000_000L // 2026-12-15 09:53 in Mexico City
        show(f, Locale.US)
        waitFor("Will reminders ring?")
        onNodeWithText("2026-12-15", substring = true).assertExists()
        onNodeWithText("Appearance").assertExists()
        onNodeWithText("Run setup again").assertExists()
        // No sync in this build: no sync section at all.
        assertEquals(0, onAllNodesWithText("Sync with your own server", substring = true).fetchSemanticsNodes().size)

        openPreview("Safety copies (1)", "Restore this copy", "Merge this backup?")
        onNodeWithText("• Testamol 500 mg").assertExists()
        onNodeWithText("• Placebina").assertExists()
        waitUntil(timeoutMillis = 15_000) { runCatching { onNodeWithText("Replace all data…").assertIsEnabled() }.isSuccess }

        // A reminder starts ringing while the preview is open: Replace is blocked, with the reason.
        f.reminders.ringing.value = true
        waitFor("Replace isn't available while a reminder is ringing", substring = true)
        onNodeWithText("Replace all data…").assertIsNotEnabled()
        onNodeWithText("Merge").assertIsEnabled()

        f.reminders.ringing.value = false
        waitGone("Replace isn't available while a reminder is ringing", substring = true)
        waitUntil(timeoutMillis = 15_000) { runCatching { onNodeWithText("Replace all data…").assertIsEnabled() }.isSuccess }

        // Replace → second confirm with the counts, then cancel: nothing replaced.
        onNodeWithText("Replace all data…").performClick()
        waitFor("Replace all data?")
        onNodeWithText("Now on this device", substring = true).assertExists()
        onNodeWithText("Cancel").performClick()
        waitGone("Replace all data?")
        assertEquals(0, f.reminders.reconciles)
    }

    @Test fun english_with_sync_connected_replace_blocked() = runComposeUiTest {
        val sync = FakeSyncUi(connected = true)
        val f = services(sync)
        show(f, Locale.US)
        waitFor("Server: dosis.example.com")
        onNodeWithText("Sync with your own server (experimental)").assertExists()
        onNodeWithText("Up to date.").assertExists()

        openPreview("Safety copies (1)", "Restore this copy", "Merge this backup?")
        waitFor("Replace isn't available while sync is on", substring = true)
        onNodeWithText("Replace all data…").assertIsNotEnabled()
    }

    @Test fun english_connect_flow_splits_a_pasted_code_and_tests_on_next() = runComposeUiTest {
        val sync = FakeSyncUi(connected = false)
        val f = services(sync)
        show(f, Locale.US)
        waitFor("Connect…")
        onNodeWithText("Connect…").performScrollTo().performClick()
        waitFor("Connect a sync server")
        onNodeWithText("Server address").performTextInput("https://dosis.example.com#dsk_abc123")
        waitFor("https://dosis.example.com")
        assertEquals(0, sync.tests, "nothing is contacted before Next")
        onNodeWithText("Next").performClick()
        waitFor("Server found (Dosis server 1.4.0). The token works.")
        assertEquals("https://dosis.example.com" to "dsk_abc123", sync.lastTest)
        onNodeWithText("Should this device ring for doses?").assertExists()
    }

    @Test fun english_cleartext_message_follows_the_debug_flag() = runComposeUiTest {
        val sync = FakeSyncUi(connected = false, test = SyncTestResult.BadUrl(com.hazzatur.dosis.shared.sync.SyncUrl.Problem.CLEARTEXT_NOT_ALLOWED))
        val f = services(sync)
        show(f, Locale.US)
        waitFor("Connect…")
        onNodeWithText("Connect…").performScrollTo().performClick()
        waitFor("Connect a sync server")
        onNodeWithText("Server address").performTextInput("http://dosis.example.com")
        onNodeWithText("Token").performTextInput("dsk_abc")
        onNodeWithText("Next").performClick()
        // FakeServices is a debug build.
        waitFor("plain http only works for a test server", substring = true)
    }

    @Test fun spanish_with_ringing_and_sync() = runComposeUiTest {
        val sync = FakeSyncUi(connected = true)
        val f = services(sync)
        f.reminders.ringing.value = true
        show(f, Locale.forLanguageTag("es-MX"))
        waitFor("¿Sonarán los recordatorios?")
        onNodeWithText("Apariencia").assertExists()
        waitFor("Servidor: dosis.example.com")

        openPreview("Copias de protección (1)", "Restaurar esta copia", "¿Combinar este respaldo?")
        // Ringing wins over sync (RestoreMode.replace).
        waitFor("No puedes reemplazar mientras suena un recordatorio", substring = true)
        onNodeWithText("Reemplazar todos los datos…").assertIsNotEnabled()

        f.reminders.ringing.value = false
        waitFor("No puedes reemplazar mientras la sincronización está activada", substring = true)
        onNodeWithText("Reemplazar todos los datos…").assertIsNotEnabled()
    }

    @Test fun reminders_off_banner_follows_the_v04_rule() = runComposeUiTest {
        val sync = FakeSyncUi(connected = true)
        val f = services(sync)
        show(f, Locale.US) { com.hazzatur.dosis.sync.RemindersOffBanner() }
        waitForIdle()
        assertEquals(0, onAllNodesWithText("This device won't ring for doses.").fetchSemanticsNodes().size)
        kotlinx.coroutines.runBlocking { f.settings.setRemindersOnThisDevice(false) }
        waitFor("This device won't ring for doses.")
        onNodeWithText("Turn on").performClick()
        waitUntil(timeoutMillis = 15_000) { sync.remindersHere == listOf(true) }
    }
}

/** A sync engine that never touches the network. [connected]: configured, last good sync 10 minutes ago. */
private class FakeSyncUi(
    connected: Boolean,
    private val test: SyncTestResult = SyncTestResult.Ok("https://dosis.example.com", "dosis.example.com", "1.4.0", 0),
) : SyncUi {
    private val now = kotlin.time.Instant.parse("2026-12-14T15:00:00Z").toEpochMilliseconds()
    override val status = MutableStateFlow(
        if (connected) SyncUiStatus(SyncUiState.OK, lastSuccessAt = now - 10 * 60_000L, serverHost = "dosis.example.com")
        else SyncUiStatus(),
    )
    var tests = 0
    var lastTest: Pair<String, String>? = null
    val remindersHere = mutableListOf<Boolean>()

    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult {
        tests++
        lastTest = urlInput to tokenInput
        return test
    }
    override suspend fun preflight(url: String, token: String) = SyncPreflight(2, 5, null)
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? = SyncUiState.OK
    override suspend fun syncNow(): SyncUiState = status.value.state
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = SyncUiState.OK
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = SyncDisconnectResult.Done(null)
    override suspend fun setRemindersOnThisDevice(on: Boolean) { remindersHere += on }
    override suspend fun isConnected(): Boolean = status.value.configured
    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}
}
