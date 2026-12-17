package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.desktop.engine.ZoneWatcher
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.desktop.notify.NotifierCaps
import com.hazzatur.dosis.shared.db.DoseStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The desktop reminder engine on a fake wall clock (Mexico City), in-memory Room, fake notification service. */
class EngineTest {
    private val log = mutableListOf<String>()
    private var h: Harness? = null

    @Before fun captureLog() { Log.sink = { synchronized(log) { log += it } } }

    @After fun tearDown() {
        h?.close()
        Log.sink = { System.err.println(it) }
        // Log hygiene: whatever happened above, no medicine name reached the log.
        synchronized(log) { assertTrue(log.none { "Testamol" in it || "Placebina" in it }, "health data in log: $log") }
    }

    private fun harness(startMs: Long, sync: com.hazzatur.dosis.platform.SyncUi? = null, zones: ZoneWatcher? = null) =
        Harness(startMs, sync = sync, zones = zones).also { h = it }

    @Test fun doseRingsOnceAtItsTimeWithoutNames() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(7, 0)
        assertEquals(0, h.fake.shown.size)
        assertEquals(mx(8, 0), h.engine.nextAlarmAt())
        h.at(8, 0)
        assertEquals(1, h.fake.shown.size)
        val n = h.fake.shown.single().notice
        // v0.7: the person label is always there; one person keeps the v0.6 "Take all".
        assertEquals("Person 1 · 08:00 · 1 due", n.summary)
        assertEquals("Open Dosis", n.body, "names are off by default")
        assertEquals(listOf(Notifier.ACTION_DEFAULT, Notifier.ACTION_TAKE, Notifier.ACTION_SNOOZE), n.actions.map { it.first })
        assertEquals("Take all", n.actions.single { it.first == Notifier.ACTION_TAKE }.second)
        assertTrue(n.suppressSound)
        assertEquals(1, h.sound.starts)
        assertEquals(true, h.sound.lastLoop)
        assertTrue(h.sound.lastMaxMs <= 3 * 60_000L)
        assertTrue(h.engine.ringing.value)
        h.at(8, 0)
        assertEquals(1, h.fake.shown.size, "no second alert in the same minute")
        assertEquals(0, h.raises)
    }

    @Test fun namesOnlyWhenTurnedOnAndNeverWhileInhibited() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.prefs.setNotificationNames(true)
        h.at(8, 0)
        assertTrue("Testamol" in h.fake.shown.last().notice.body)
        h.fake.caps = NotifierCaps(daemon = true, actions = true, inhibited = true)
        h.engine.stopRing()
        h.at(20, 0)
        val n = h.fake.shown.last().notice
        assertFalse("Testamol" in n.body, "Inhibited: names-free")
        assertFalse(n.suppressSound)
        assertFalse(n.soundHint)
        assertEquals(1, h.sound.starts, "Inhibited: no sound")
        assertEquals(0, h.raises, "Inhibited: never raise a window")
    }

    @Test fun suspendTwoHoursGivesOneCatchUp() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(7, 0)
        // Laptop suspended 07:00 → 09:00: the 08:00 dose fires once, late, with the catch-up copy.
        h.at(9, 0)
        assertEquals(1, h.fake.shown.size)
        assertTrue(h.fake.shown.single().notice.body.startsWith("CATCH-UP 08:00"))
        h.at(9, 0)
        assertEquals(1, h.fake.shown.size)
        // A re-alert of a catch-up slot keeps the copy.
        h.at(9, 10)
        assertEquals(2, h.fake.shown.size)
        assertTrue(h.fake.shown.last().notice.body.startsWith("CATCH-UP"))
        assertEquals(h.fake.shown.first().id, h.fake.shown.last().id, "one notification per slot (replaces_id)")
    }

    @Test fun pullBeforeCatchUpWhenConnected() = runBlocking<Unit> {
        lateinit var hh: Harness
        // The phone already logged it: the pull marks the dose taken, so nothing rings here.
        val sync = FakeSync(connected = true) {
            val d = hh.db.doses().pendingInSlot(mx(8, 0)).single()
            hh.repo.take(d.id, mx(8, 1))
        }
        hh = harness(mx(7, 0), sync = sync)
        hh.import(TWICE_DAILY)
        hh.at(7, 0)
        hh.at(9, 0)
        assertEquals(1, sync.syncs)
        assertEquals(1, hh.engine.stats.pulls)
        assertEquals(0, hh.fake.shown.size)
        assertEquals(0, hh.sound.starts)
        // On time (not a catch-up): no pull.
        hh.at(20, 0)
        assertEquals(1, sync.syncs)
        assertEquals(1, hh.fake.shown.size)
    }

    @Test fun supersededDuringSuspendClosesTheOldSlot() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(EVERY_4H)
        h.at(8, 0)
        assertEquals(1, h.fake.shown.size)
        val first = h.fake.shown.single().id
        // Suspended 08:00 → 12:30: the 08:00 dose is now "not logged" (the 12:00 one is due).
        h.at(12, 30)
        assertTrue(first in h.fake.closed, "superseded slot closed")
        val last = h.fake.shown.last()
        assertTrue(last.notice.body.startsWith("CATCH-UP 12:00"))
        assertEquals(2, h.fake.shown.size, "the 08:00 slot does not re-alert")
        val old = h.db.doses().pendingInSlot(mx(8, 0)).single()
        assertEquals(null, old.nextAlertAt)
    }

    @Test fun importWithPastDosesDoesNotRingThem() = runBlocking<Unit> {
        val h = harness(mx(15, 0))
        h.import(TWICE_DAILY)
        h.at(15, 0)
        assertEquals(0, h.fake.shown.size)
        assertEquals(0, h.sound.starts)
        assertEquals(mx(20, 0), h.engine.nextAlarmAt())
        h.at(20, 0)
        assertEquals(1, h.fake.shown.size)
    }

    @Test fun fourAlertCap() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        for (m in listOf(0, 10, 20, 30, 40, 50)) h.at(8, m)
        assertEquals(4, h.fake.shown.size, "default cap: 4 alerts")
        assertTrue(h.fake.shown.drop(1).all { it.notice.summary.startsWith("Again") })
        assertEquals(mx(20, 0), h.engine.nextAlarmAt())
    }

    @Test fun takeAllFromTheNotificationLogsTheSlot() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val id = h.fake.shown.single().id
        h.clock.set(8, 2)
        h.engine.handleAction(id, Notifier.ACTION_TAKE)
        val d = h.db.doses().byId(h.db.doses().range(mx(8, 0), mx(8, 1)).single().id)
        assertEquals(DoseStatus.TAKEN, d?.status)
        assertTrue(id in h.fake.closed)
        assertFalse(h.engine.ringing.value)
        assertTrue(h.sound.stops > 0)
    }

    @Test fun snoozeFromTheNotification() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val id = h.fake.shown.single().id
        h.engine.handleAction(id, Notifier.ACTION_SNOOZE)
        val d = h.db.doses().pendingInSlot(mx(8, 0)).single()
        assertEquals(mx(8, 10), d.nextAlertAt)
        assertTrue(id in h.fake.closed)
        h.at(8, 5)
        assertEquals(1, h.fake.shown.size)
        h.at(8, 10)
        assertEquals(2, h.fake.shown.size)
    }

    @Test fun dismissStopsTheSoundButNotTheReminders() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val id = h.fake.shown.single().id
        h.engine.handleClosed(id, Notifier.CLOSED_DISMISSED)
        assertFalse(h.engine.ringing.value)
        h.at(8, 10)
        assertEquals(2, h.fake.shown.size)
        assertEquals(0, h.fake.shown.last().replaces, "closed: a new notification")
    }

    @Test fun takenElsewhereClosesAndSilences() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val id = h.fake.shown.single().id
        h.repo.takeAllInSlot(mx(8, 0))
        h.at(8, 1)
        assertTrue(id in h.fake.closed)
        assertFalse(h.engine.ringing.value)
    }

    @Test fun noDaemonRaisesTheWindowAndStillRings() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.fake.caps = NotifierCaps.none("dbus_no_address")
        h.import(TWICE_DAILY)
        h.at(8, 0)
        assertEquals(0, h.fake.shown.size)
        assertEquals(1, h.raises)
        assertEquals(1, h.sound.starts)
        synchronized(log) { assertTrue(log.any { it == "dosis: dbus_no_address" }) }
    }

    @Test fun noActionsMeansPlainNotificationAndRaise() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.fake.caps = NotifierCaps(daemon = true, actions = false, inhibited = false)
        h.import(TWICE_DAILY)
        h.at(8, 0)
        assertTrue(h.fake.shown.single().notice.actions.isEmpty())
        assertEquals(1, h.raises)
    }

    @Test fun failedNotificationFallsBackToPlainWords() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.fake.failShow = true
        h.import(TWICE_DAILY)
        h.at(8, 0)
        assertEquals(1, h.raises, "even the plain one failed: the window")
        assertEquals(1, h.engine.stats.fallbacks)
    }

    @Test fun doesNotRingHereWhenSyncedAndTurnedOff() = runBlocking<Unit> {
        val h = harness(mx(7, 0), sync = FakeSync(connected = true))
        h.import(TWICE_DAILY)
        h.settings.setRemindersOnThisDevice(false)
        h.at(8, 0)
        assertEquals(0, h.fake.shown.size)
        assertEquals(0, h.sound.starts)
        // Bookkeeping still ran: turning it back on never replays the old alert.
        assertEquals(1, h.db.doses().pendingInSlot(mx(8, 0)).single().alertCount)
    }

    @Test fun turningRemindersHereOffSilencesAndClears() = runBlocking<Unit> {
        val h = harness(mx(7, 0), sync = FakeSync(connected = true))
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val id = h.fake.shown.single().id
        assertTrue(h.engine.ringing.value)
        h.settings.setRemindersOnThisDevice(false)
        h.at(8, 1)
        assertFalse(h.engine.ringing.value)
        assertTrue(id in h.fake.closed)
    }

    @Test fun testReminderUsesTheRealPath() = runBlocking<Unit> {
        val h = harness(mx(7, 0))
        h.engine.showTest()
        repeat(50) { if (h.fake.shown.isEmpty()) kotlinx.coroutines.delay(20) }
        val n = h.fake.shown.single()
        assertEquals("Test", n.notice.summary)
        assertTrue(h.engine.ringing.value)
        h.engine.handleClosed(n.id, Notifier.CLOSED_DISMISSED)
        assertFalse(h.engine.ringing.value)
    }

    @Test fun timeZoneChangeIsPickedUpOnTheNextTick() = runBlocking<Unit> {
        var tz: String? = null
        var applied: String? = null
        var current = "America/Mexico_City"
        val dir = Files.createTempDirectory(Files.createDirectories(java.nio.file.Paths.get("build/tmp")), "tz")
        val link = dir.resolve("localtime")
        Files.createSymbolicLink(link, java.nio.file.Paths.get("/usr/share/zoneinfo/America/Mexico_City"))
        val zw = ZoneWatcher(env = { tz }, localtime = link, apply = { applied = it; current = it!! }, current = { current })
        val h = harness(mx(7, 0), zones = zw)
        h.import(TWICE_DAILY)
        h.at(7, 0)
        assertEquals(null, applied)
        // timedatectl set-timezone: /etc/localtime now points elsewhere.
        Files.delete(link)
        Files.createSymbolicLink(link, java.nio.file.Paths.get("/usr/share/zoneinfo/Europe/Madrid"))
        h.at(7, 1)
        assertEquals("Europe/Madrid", applied)
        // TZ wins over /etc/localtime.
        tz = "Asia/Tokyo"
        h.at(7, 2)
        assertEquals("Asia/Tokyo", applied)
        tz = ":/usr/share/zoneinfo/America/Bogota"
        assertEquals("America/Bogota", zw.systemZoneId())
        tz = "SYSTEM"
        assertEquals("Europe/Madrid", zw.systemZoneId(), "never SYSTEM")
        assertNotNull(h.engine.nextAlarmAt())
        dir.toFile().deleteRecursively()
    }
}
