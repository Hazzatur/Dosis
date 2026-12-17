package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A connected SyncUi that only knows its connect code (counts the reads: nothing is read before the confirm). */
private class CodeSync(state: SyncUiState, var code: String? = FakeCodes.CODE) : SyncUi {
    override val status = MutableStateFlow(SyncUiStatus(state, serverHost = if (state == SyncUiState.OFF) null else FakeCodes.HOST))
    var reads = 0
    override suspend fun connectCode(): String? {
        reads++
        return code
    }
    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult = error("unused")
    override suspend fun preflight(url: String, token: String): SyncPreflight = error("unused")
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? = error("unused")
    override suspend fun syncNow(): SyncUiState = error("unused")
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = error("unused")
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = error("unused")
    override suspend fun setRemindersOnThisDevice(on: Boolean) = error("unused")
    override suspend fun isConnected(): Boolean = true
    @Composable override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}
}

/** Android-like owner check: counts calls and answers with [answer] (a deferred: the "credential screen" is up until completed). */
private class OwnerSlots : SettingsSlots {
    var calls = 0
    var answer = CompletableDeferred(true)
    @Composable override fun rememberConfirmOwner(): (suspend () -> Boolean)? = {
        calls++
        answer.await()
    }
}

private class TestLifecycle : LifecycleOwner {
    val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle get() = registry
}

@OptIn(ExperimentalTestApi::class)
class ShowCodeTest {
    private val saved = Locale.getDefault()
    private val closers = ArrayList<() -> Unit>()

    @AfterTest fun restore() {
        closers.forEach { it() }
        Locale.setDefault(saved)
    }

    private fun services(sync: SyncUi, platform: String = Platform.DESKTOP): AppServices {
        val f = FakeServices(sync = sync)
        closers += { f.db.close() }
        if (platform == Platform.DESKTOP) return f
        return object : AppServices by f {
            override val platform = Platform(platform, isDebug = false)
        }
    }

    private fun ComposeUiTest.show(
        sync: SyncUi,
        platform: String = Platform.DESKTOP,
        slots: SettingsSlots? = null,
        lifecycle: TestLifecycle = TestLifecycle(),
        locale: Locale = Locale.US,
        timeoutMs: Long? = null,
    ) {
        Locale.setDefault(locale)
        val s = services(sync, platform)
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(
                    LocalServices provides s,
                    LocalLifecycleOwner provides lifecycle,
                    LocalSettingsSlots provides (slots ?: LocalSettingsSlots.current),
                ) {
                    Column {
                        // A short timeout keeps the auto-close test to a few hundred frames (2 minutes of frames
                        // outran runTest's 60 s wall-clock limit on CI).
                        if (timeoutMs == null) ShowConnectCodeEntry() else ShowConnectCode(sync, isComputer = true, timeoutMs = timeoutMs)
                    }
                }
            }
        }
    }

    private val button = "Show connect code"
    private val qr = "QR connect code for ${FakeCodes.HOST}"
    private val tokenA11y = "Token, hidden from screen readers"

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.openCode() {
        onNodeWithText(button).performClick()
        onNodeWithText("Show code").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescriptionCount(qr) > 0 }
    }

    private fun ComposeUiTest.onAllNodesWithContentDescriptionCount(d: String): Int =
        allNodes().count { n -> n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == d } }

    /**
     * Every semantics node of every window (the dialogs are their own roots), as accessibility sees them: the merged
     * tree, where `clearAndSetSemantics` really removes the descendants (the unmerged tree keeps "replaced" children).
     */
    private fun ComposeUiTest.allNodes(): List<SemanticsNode> {
        val roots = onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
        fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::walk)
        return roots.flatMap(::walk)
    }

    /** Everything the accessibility tree exposes as text. */
    private fun ComposeUiTest.a11yText(): String = allNodes().joinToString("\n") { n ->
        val c = n.config
        (c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(c.getOrNull(SemanticsProperties.EditableText)?.text, c.getOrNull(SemanticsProperties.StateDescription), c.getOrNull(SemanticsProperties.TestTag))
            ).joinToString(" | ")
    }

    @Test fun hiddenWhenNotConnectedOrTheTokenFailed() = runComposeUiTest {
        val off = CodeSync(SyncUiState.OFF)
        val failed = CodeSync(SyncUiState.AUTH_FAILED)
        val offServices = services(off)
        val failedServices = services(failed)
        setContent {
            DosisTheme(AppSettings()) {
                Column {
                    CompositionLocalProvider(LocalServices provides offServices) { ShowConnectCodeEntry() }
                    CompositionLocalProvider(LocalServices provides failedServices) { ShowConnectCodeEntry() }
                }
            }
        }
        waitForIdle()
        assertTrue(!has(button), "no button while OFF or AUTH_FAILED")
        // A failed token while connected also hides it, and a working one shows it again.
        failed.status.value = SyncUiStatus(SyncUiState.OK, serverHost = FakeCodes.HOST)
        waitUntil(timeoutMillis = 5_000) { has(button) }
        failed.status.value = SyncUiStatus(SyncUiState.AUTH_FAILED, serverHost = FakeCodes.HOST)
        waitUntil(timeoutMillis = 5_000) { !has(button) }
        assertEquals(0, off.reads + failed.reads)
    }

    @Test fun confirmComesBeforeTheCodeAndTheComputerLineOnDesktop() = runComposeUiTest {
        val sync = CodeSync(SyncUiState.OK)
        show(sync)
        onNodeWithText(button).performClick()
        onNodeWithText("Show your connect code?").assertExists()
        onNodeWithText("This code is the key to all the health data", substring = true).assertExists()
        onNodeWithText("On a computer, screenshots, screen sharing", substring = true).assertExists()
        assertEquals(0, sync.reads, "the code is not read before the confirm")
        assertEquals(0, onAllNodesWithContentDescriptionCount(qr))
        // Cancel: nothing read, nothing shown.
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertTrue(!has("Show your connect code?"))
        assertEquals(0, sync.reads)
        openCode()
        assertEquals(1, sync.reads)
    }

    @Test fun androidAsksTheOwnerFirstAndHasNoComputerLine() = runComposeUiTest {
        val sync = CodeSync(SyncUiState.OK)
        val slots = OwnerSlots().apply { answer = CompletableDeferred() }
        val life = TestLifecycle()
        show(sync, Platform.ANDROID, slots, life)
        onNodeWithText(button).performClick()
        assertTrue(!has("On a computer, screenshots"), "Android: FLAG_SECURE instead of the computer line")
        onNodeWithText("Show code").performClick()
        waitUntil(timeoutMillis = 5_000) { slots.calls == 1 }
        // The credential screen stops the activity: that must not cancel anything (the close is armed only later).
        runOnIdle { life.registry.currentState = Lifecycle.State.CREATED }
        runOnIdle { life.registry.currentState = Lifecycle.State.RESUMED }
        assertEquals(0, sync.reads, "nothing read while the owner check is pending")
        slots.answer.complete(true)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescriptionCount(qr) > 0 }
        assertEquals(1, sync.reads)
        // Now armed: leaving the app hides it and says why.
        runOnIdle { life.registry.currentState = Lifecycle.State.CREATED }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescriptionCount(qr) == 0 }
        assertTrue(has("The code was hidden. Show it again if you still need it."))
    }

    @Test fun refusedOwnerCheckShowsNothing() = runComposeUiTest {
        val sync = CodeSync(SyncUiState.OK)
        val slots = OwnerSlots().apply { answer = CompletableDeferred(false) }
        show(sync, Platform.ANDROID, slots)
        onNodeWithText(button).performClick()
        onNodeWithText("Show code").performClick()
        waitUntil(timeoutMillis = 5_000) { slots.calls == 1 }
        waitForIdle()
        assertEquals(0, sync.reads)
        assertEquals(0, onAllNodesWithContentDescriptionCount(qr))
        assertTrue(!has("Can't read this device's connect code"))
        onNodeWithText(button).assertExists()
    }

    @Test fun codeDialogShowsAddressAndTokenButTheTokenNeverReachesAccessibility() = runComposeUiTest {
        val sync = CodeSync(SyncUiState.OK)
        show(sync)
        openCode()
        // Order of AU14 present: QR, how-to, address, token, footer, Hide.
        onNodeWithText("Settings → Data → Connect…", substring = true).assertExists()
        onNodeWithText("Server address").assertExists()
        onNodeWithText(FakeCodes.URL).assertExists()
        onNodeWithText("Token").assertExists()
        onNodeWithContentDescription(tokenA11y).assertExists()
        onNodeWithText("Closes by itself after 2 minutes", substring = true).assertExists()
        // The QR description names the host only, and no node anywhere carries the token or a piece of it.
        val text = a11yText()
        assertTrue(FakeCodes.HOST in text)
        assertTrue(FakeCodes.TOKEN !in text, "token in the accessibility tree")
        val distinctive = ShowCodeRules.groups(FakeCodes.TOKEN).drop(2) // after "dsk_TEST"
        assertTrue(distinctive.none { it in text }, "a token group in the accessibility tree (synthetic): " + distinctive.filter { it in text })
        // The token is drawn (the groups are on screen); the QR decodes to the exact code.
        val (px, w, h) = onNodeWithContentDescription(qr, useUnmergedTree = true).capturePixels()
        assertEquals(FakeCodes.CODE, decodeQr(px, w, h))
        // Hide: closed, no "hidden" notice (the user did it).
        onNodeWithText("Hide code").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescriptionCount(qr) == 0 }
        assertTrue(!has("The code was hidden"))
    }

    @Test fun closesByItselfAfterTwoMinutes() = runComposeUiTest {
        assertEquals(2 * 60_000L, SHOW_CODE_TIMEOUT_MS)
        val timeout = 10_000L
        val sync = CodeSync(SyncUiState.OK)
        show(sync, timeoutMs = timeout)
        openCode()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(timeout - 5_000)
        assertEquals(1, onAllNodesWithContentDescriptionCount(qr), "still shown before 2 minutes")
        mainClock.advanceTimeBy(10_000)
        mainClock.autoAdvance = true
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescriptionCount(qr) == 0 }
        assertTrue(has("The code was hidden. Show it again if you still need it."))
        // Showing it again clears the notice.
        onNodeWithText(button).performClick()
        waitForIdle()
        assertTrue(!has("The code was hidden"))
    }

    @Test fun unreadableCodeSaysSo() = runComposeUiTest {
        val sync = CodeSync(SyncUiState.OK, code = null)
        show(sync, locale = Locale.forLanguageTag("es-MX"))
        onNodeWithText("Mostrar código de conexión").performClick()
        onNodeWithText("¿Mostrar tu código de conexión?").assertExists()
        onNodeWithText("Mostrar código").performClick()
        waitUntil(timeoutMillis = 5_000) { has("No se puede leer el código de conexión de este dispositivo.") }
        assertEquals(1, sync.reads)
        // A malformed code (spaces in the token) is not shown either.
        assertNull(ShowCodeRules.prepare("dosis1:https://dosis.example.invalid#dsk_ TEST"))
        assertNull(ShowCodeRules.prepare("https://dosis.example.invalid"))
    }

    @Test fun tokenGroupsAreExactlyTheToken() {
        for (t in listOf(FakeCodes.TOKEN, FakeCodes.LONG_TOKEN, "dsk_x", "abcd", "abcde")) {
            val g = ShowCodeRules.groups(t)
            assertEquals(t, g.joinToString(""), "no character added or lost")
            assertTrue(g.all { it.length in 1..4 && it.none(Char::isWhitespace) })
        }
        val shown = assertNotNull(ShowCodeRules.prepare(FakeCodes.LONG_CODE))
        assertEquals(FakeCodes.LONG_TOKEN, shown.token)
        assertEquals(FakeCodes.URL, shown.url)
        assertEquals(FakeCodes.HOST, shown.host)
        assertTrue(FakeCodes.LONG_TOKEN !in shown.toString())
    }
}
