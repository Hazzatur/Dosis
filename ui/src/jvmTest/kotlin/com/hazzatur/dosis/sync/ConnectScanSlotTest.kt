package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.NoSettingsSlots
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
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
 * The connect dialog's scan slot (v0.6, QS): nothing on desktop/web (the default), and on Android a scanned code only
 * fills the two fields like a paste (no server contact, no step change) until the user taps Next. The confirm step
 * always shows the "connect only to a server you trust" line (redteam H3). Synthetic code, never a real token.
 */
@OptIn(ExperimentalTestApi::class)
class ConnectScanSlotTest {
    private val saved = Locale.getDefault()
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun restore() {
        opened.forEach { it.db.close() }
        Locale.setDefault(saved)
    }

    /** Stands in for the Android scanner: one button that "scans" [code]. */
    private class FakeScanSlots(private val code: String) : SettingsSlots {
        @Composable
        override fun ConnectScan(enabled: Boolean, onCode: (String) -> Unit) {
            Button(onClick = { onCode(code) }, enabled = enabled) { Text("Fake scan") }
        }
    }

    private fun ComposeUiTest.show(sync: SyncUi, slots: SettingsSlots, locale: Locale) {
        val f = FakeServices(sync = sync).also { opened += it }
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides f, LocalDateTimeText provides dt, LocalSettingsSlots provides slots) {
                    Column { SyncSection() }
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    @Test fun default_slot_renders_nothing() = runComposeUiTest {
        setContent { Column(Modifier.testTag("host")) { NoSettingsSlots.ConnectScan(enabled = true) {} } }
        onNodeWithTag("host").onChildren().assertCountEquals(0)
    }

    @Test fun scanned_code_fills_the_fields_and_never_advances() = runComposeUiTest {
        val sync = ScanFakeSyncUi()
        show(sync, FakeScanSlots("dosis1:https://sync.example.org#dsk_scan123"), Locale.US)
        waitFor("Connect…")
        onNodeWithText("Connect…").performClick()
        waitFor("Connect a sync server")
        onNodeWithText("Fake scan").performClick()
        waitFor("https://sync.example.org")
        assertEquals(0, sync.tests, "a scan never contacts the server")
        onNodeWithText("Connect a sync server").assertExists()
        assertEquals(0, onAllNodesWithText("Merge data with the server?").fetchSemanticsNodes().size)
        onNodeWithText("Next").performClick()
        waitFor("Merge data with the server?")
        assertEquals("https://sync.example.org" to "dsk_scan123", sync.lastTest)
        onNodeWithText(
            "Connect only to a server that you, or someone you trust, runs: everything in Dosis will be copied to sync.example.org.",
        ).assertExists()
    }

    @Test fun default_slot_shows_paste_but_no_scan_button() = runComposeUiTest {
        val sync = ScanFakeSyncUi()
        show(sync, NoSettingsSlots, Locale.forLanguageTag("es-MX"))
        waitFor("Conectar…")
        onNodeWithText("Conectar…").performClick()
        waitFor("Conectar un servidor")
        assertEquals(0, onAllNodesWithText("Fake scan").fetchSemanticsNodes().size)
        onNodeWithText("Pegar código de conexión").assertExists()
    }

    @Test fun spanish_confirm_always_shows_the_trust_line() = runComposeUiTest {
        val sync = ScanFakeSyncUi()
        show(sync, FakeScanSlots("dosis1:https://sync.example.org#dsk_scan123"), Locale.forLanguageTag("es-MX"))
        waitFor("Conectar…")
        onNodeWithText("Conectar…").performClick()
        waitFor("Conectar un servidor")
        onNodeWithText("Fake scan").performClick()
        waitFor("https://sync.example.org")
        onNodeWithText("Siguiente").performClick()
        waitFor(
            "Conéctate solo a un servidor que administres tú o alguien de tu confianza: todo lo que hay en Dosis se va a copiar a sync.example.org.",
        )
    }
}

/** A sync engine that never touches the network; not connected. */
private class ScanFakeSyncUi : SyncUi {
    override val status = MutableStateFlow(SyncUiStatus())
    var tests = 0
    var lastTest: Pair<String, String>? = null

    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult {
        tests++
        lastTest = urlInput to tokenInput
        return SyncTestResult.Ok("https://sync.example.org", "sync.example.org", "1.4.0", 0)
    }
    override suspend fun preflight(url: String, token: String) = SyncPreflight(2, 5, null)
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? = SyncUiState.OK
    override suspend fun syncNow(): SyncUiState = status.value.state
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = SyncUiState.OK
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = SyncDisconnectResult.Done(null)
    override suspend fun setRemindersOnThisDevice(on: Boolean) {}
    override suspend fun isConnected(): Boolean = status.value.configured
    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}
}
