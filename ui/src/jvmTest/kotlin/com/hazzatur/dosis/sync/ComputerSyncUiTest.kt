package com.hazzatur.dosis.sync

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.testing.FixedClock
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Desktop/web notices: catch-up card, staleness line, clock-skew banner (en + es plurals), zone confirm. */
@OptIn(ExperimentalTestApi::class)
class ComputerSyncUiTest {
    private val saved = Locale.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val now = Instant.parse("2026-12-14T15:00:00Z")
    private val closers = ArrayList<() -> Unit>()

    @AfterTest fun restore() {
        CatchUpNotices.clearAll()
        // Wait for the coroutines before the database closes (a query still running would crash the JVM).
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        closers.forEach { it() }
        Locale.setDefault(saved)
    }

    private fun services(snapshot: SyncSnapshot?, platform: String = Platform.DESKTOP): AppServices {
        val clock = FixedClock(now)
        lateinit var f: FakeServices
        val ctl = snapshot?.let { s ->
            CommonSyncController(InMemorySyncStateStore(s.encode()), com.hazzatur.dosis.data.SettingsStore(com.hazzatur.dosis.testing.MemoryPreferences()),
                repo = { f.repo }, reminders = { null }, scope = scope, isDebug = false, clock = clock)
        }
        f = FakeServices(clock = clock, sync = ctl)
        closers += { f.db.close() }
        if (ctl != null) runBlocking { kotlinx.coroutines.withTimeout(5_000) { while (ctl.status.value.state == SyncUiState.OFF) kotlinx.coroutines.delay(10) } }
        if (platform == Platform.DESKTOP) return f
        return object : AppServices by f {
            override val platform = Platform(platform, isDebug = false)
        }
    }

    private fun ComposeUiTest.show(s: AppServices, locale: Locale, content: @Composable () -> Unit) {
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of("America/Mexico_City") })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides s, LocalDateTimeText provides dt) { content() }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private val connectedStale = SyncSnapshot(
        url = "https://sync.example.test", token = "t", state = "OK",
        lastOkAt = now.toEpochMilliseconds() - 60 * 60_000L, clockSkewMs = 12 * 60_000L,
    )

    @Test fun notices_in_english() = runComposeUiTest {
        CatchUpNotices.post(Instant.parse("2026-12-14T14:00:00Z").toEpochMilliseconds())
        show(services(connectedStale), Locale.US) { Column { ComputerSyncNotices(); ClockSkewNote() } }
        waitFor("while this computer was asleep")
        onNodeWithText("Due at 8:00", substring = true).assertExists()
        onNodeWithText("Last synced 8:00", substring = true).assertExists()
        onNodeWithText(". Doses logged on your other devices since then don't show here yet.", substring = true).assertExists()
        assertEquals(2, onAllNodesWithText("This computer's clock is 12 minutes off", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun notices_in_spanish() = runComposeUiTest {
        show(services(connectedStale.copy(clockSkewMs = -7 * 60_000L)), Locale.forLanguageTag("es-MX")) { ComputerSyncNotices() }
        waitFor("Última sincronización")
        onNodeWithText("tiene 7 minutos de diferencia", substring = true).assertExists()
    }

    @Test fun nothing_when_fresh_or_on_android() = runComposeUiTest {
        val fresh = connectedStale.copy(lastOkAt = now.toEpochMilliseconds() - 60_000L, clockSkewMs = 60_000L)
        CatchUpNotices.post(now.toEpochMilliseconds())
        val android = services(connectedStale, Platform.ANDROID)
        val s = services(fresh)
        show(s, Locale.US) { Column { ComputerSyncNotices(); CompositionLocalProvider(LocalServices provides android) { ComputerSyncNotices(); ClockSkewNote() } } }
        waitFor("while this computer was asleep")
        assertEquals(1, onAllNodesWithText("while this computer was asleep", substring = true).fetchSemanticsNodes().size, "Android shows nothing")
        assertTrue(onAllNodesWithText("Last synced", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("clock is", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun zone_confirm_before_saving() = runComposeUiTest {
        val s = services(null, Platform.WEB)
        runBlocking {
            s.repo.importPrescription(PrescriptionFile.parse("""
                { "prescription": { "title": "Synthetic" }, "medications": [
                  { "name": "Placebina", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 2 }, "zoneId": "America/Mexico_City" } } ] }
            """.trimIndent()))
        }
        var saves by mutableIntStateOf(0)
        show(s, Locale.US) {
            val gate = rememberZoneConfirm("UTC", editingMedId = null)
            fun save() {
                if (gate.intercept { save() }) return
                saves++
            }
            Button(onClick = { save() }) { Text("Try save") }
            Text("saves=$saves")
            ZoneConfirmDialog(gate)
        }
        waitFor("Try save")
        waitUntil(timeoutMillis = 10_000) {
            onNodeWithText("Try save").performClick()
            onAllNodesWithText("This browser says your time zone is UTC", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("but your other medicines use America/Mexico_City", substring = true).assertExists()
        onNodeWithText("Save").performClick()
        waitFor("saves=1")
        onNodeWithText("Try save").performClick()
        waitFor("saves=2") // asked once per editor
    }

    @Test fun zone_utc_on_desktop_with_no_other_medicines() = runComposeUiTest {
        val s = services(null) // desktop, empty database
        var saves by mutableIntStateOf(0)
        show(s, Locale.US) {
            val gate = rememberZoneConfirm("UTC", editingMedId = null)
            fun save() {
                if (gate.intercept { save() }) return
                saves++
            }
            Button(onClick = { save() }) { Text("Try save") }
            Text("saves=$saves")
            ZoneConfirmDialog(gate)
        }
        waitFor("Try save")
        waitUntil(timeoutMillis = 10_000) {
            onNodeWithText("Try save").performClick()
            onAllNodesWithText("This computer says your time zone is UTC. If you're not in that zone", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithText("Save").performClick()
        waitFor("saves=1")
    }

    @Test fun zoneChecks() {
        assertNull(ZoneCheck.mismatch("America/Mexico_City", listOf("America/Mexico_City", "SYSTEM")))
        assertNull(ZoneCheck.mismatch("UTC", emptyList()))
        assertEquals("America/Mexico_City", ZoneCheck.mismatch("UTC", listOf("America/Mexico_City", "America/Mexico_City", "Europe/Madrid")))
        assertEquals("America/Mexico_City", ZoneCheck.mismatch("Europe/Madrid", listOf("Europe/Madrid", "America/Mexico_City")))
        assertTrue(ZoneCheck.isUtcLike("Etc/GMT+6") && ZoneCheck.isUtcLike("UTC") && !ZoneCheck.isUtcLike("America/Mexico_City"))
        // Reasons: another zone wins; UTC with nothing to compare still asks; a normal zone alone doesn't.
        assertEquals(ZoneReason.Mismatch("America/Mexico_City"), ZoneCheck.reason("UTC", listOf("America/Mexico_City")))
        assertEquals(ZoneReason.UtcOnly, ZoneCheck.reason("UTC", emptyList()))
        assertEquals(ZoneReason.UtcOnly, ZoneCheck.reason("Etc/GMT+6", listOf("Etc/GMT+6")))
        assertNull(ZoneCheck.reason("America/Mexico_City", emptyList()))
        assertNull(ZoneCheck.reason("America/Mexico_City", listOf("America/Mexico_City")))
    }

    @Test fun catchUpNoticesBookkeeping() {
        CatchUpNotices.post(3); CatchUpNotices.post(1); CatchUpNotices.post(3)
        assertEquals(listOf(1L, 3L), CatchUpNotices.slots.value)
        CatchUpNotices.retainOnly(setOf(3))
        assertEquals(listOf(3L), CatchUpNotices.slots.value)
        CatchUpNotices.clear(3)
        assertTrue(CatchUpNotices.slots.value.isEmpty())
        runBlocking { assertTrue(catchUpText("8:00 AM").startsWith("Due at 8:00 AM while this computer was asleep")) }
    }
}
