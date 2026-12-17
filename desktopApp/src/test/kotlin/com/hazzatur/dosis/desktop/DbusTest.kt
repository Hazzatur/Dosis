package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.desktop.notify.DbusNotifier
import com.hazzatur.dosis.desktop.notify.DesktopNotice
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.desktop.notify.NotifierListener
import com.hazzatur.dosis.shared.db.DoseStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** DbusNotifier against a fake notification service on a PRIVATE dbus-daemon (path socket, no service dirs). */
class DbusTest {
    private lateinit var bus: PrivateBus
    private lateinit var server: FakeNotificationServer
    private val closers = mutableListOf<AutoCloseable>()

    @Before fun start() {
        assumeTrue("dbus-daemon not installed", PrivateBus.available())
        bus = PrivateBus()
        server = FakeNotificationServer(bus)
    }

    @After fun stop() {
        closers.forEach { runCatching { it.close() } }
        if (::server.isInitialized) server.close()
        if (::bus.isInitialized) bus.close()
    }

    private fun notifier() = DbusNotifier(address = { bus.address }, appIcon = "file:///icon.png").also { n -> closers += AutoCloseable { n.shutdown() } }

    private suspend fun waitFor(what: String, cond: () -> Boolean) {
        repeat(100) { if (cond()) return; delay(30) }
        throw AssertionError("timed out waiting for $what")
    }

    @Test fun notifyArgsReplaceAndClose() = runBlocking<Unit> {
        val n = notifier()
        val caps = n.caps()
        assertTrue(caps.daemon)
        assertTrue(caps.actions)
        assertFalse(caps.inhibited)
        val notice = DesktopNotice("08:00 · 1 medicine", "Open Dosis", listOf("default" to "Open", "take" to "Take all", "snooze" to "Snooze 10 min"), soundHint = false, suppressSound = true)
        val id = assertNotNull(n.show(notice, 0))
        val c = server.calls.single()
        assertEquals("Dosis", c.appName)
        assertEquals(0L, c.replacesId)
        assertEquals("file:///icon.png", c.appIcon)
        assertEquals("08:00 · 1 medicine", c.summary)
        assertEquals("Open Dosis", c.body)
        assertEquals(listOf("default", "Open", "take", "Take all", "snooze", "Snooze 10 min"), c.actions)
        assertEquals(2.toByte(), c.hints["urgency"])
        assertEquals(true, c.hints["resident"])
        assertEquals("dosis", c.hints["desktop-entry"])
        assertEquals(true, c.hints["suppress-sound"])
        assertFalse("sound-name" in c.hints)
        assertEquals(0, c.expireTimeout, "never expires")
        // Same slot again: replaces_id.
        assertEquals(id, n.show(notice.copy(soundHint = true, suppressSound = false), id))
        assertEquals(id.toLong(), server.calls.last().replacesId)
        assertEquals("alarm-clock-elapsed", server.calls.last().hints["sound-name"])
        // CloseNotification → NotificationClosed reaches the listener.
        val closed = CopyOnWriteArrayList<Pair<Int, Int>>()
        n.setListener(object : NotifierListener {
            override fun onAction(id: Int, key: String) {}
            override fun onClosed(id: Int, reason: Int) { closed += id to reason }
        })
        n.close(id)
        assertEquals(listOf(id), server.closes)
        waitFor("NotificationClosed") { closed.isNotEmpty() }
        assertEquals(id to 3, closed.single())
    }

    @Test fun inhibitedIsRead() = runBlocking<Unit> {
        server.inhibited = true
        assertTrue(notifier().caps().inhibited)
    }

    @Test fun serviceWithoutActions() = runBlocking<Unit> {
        server.capabilities = listOf("body")
        val caps = notifier().caps()
        assertTrue(caps.daemon)
        assertFalse(caps.actions)
    }

    @Test fun noDaemonCases() = runBlocking<Unit> {
        assertEquals("dbus_no_address", DbusNotifier(address = { null }).caps().code)
        assertEquals("dbus_abstract", DbusNotifier(address = { "unix:abstract=/tmp/dbus-x,guid=1" }).caps().code)
        assertFalse(DbusNotifier(address = { "unix:path=/nonexistent/bus" }).caps().daemon)
        // A bus where nobody owns org.freedesktop.Notifications (and nothing can be activated).
        server.close()
        val caps = DbusNotifier(address = { bus.address }).caps()
        assertFalse(caps.daemon)
        assertEquals("dbus_no_notification_service", caps.code)
    }

    @Test fun pickAddress() {
        assertEquals("unix:path=/run/user/1000/bus", DbusNotifier.pickAddress("unix:path=/run/user/1000/bus"))
        assertEquals("unix:path=/b,guid=2", DbusNotifier.pickAddress("unix:abstract=/a,guid=1;unix:path=/b,guid=2"))
        assertEquals(null, DbusNotifier.pickAddress("tcp:host=localhost,port=1"))
    }

    /** The engine end to end over D-Bus: reminder → Notify; Take all via ActionInvoked → doses taken, closed. */
    @Test fun engineTakeAllAndSnoozeOverDbus() = runBlocking<Unit> {
        val h = Harness(mx(7, 0), notifier = notifier())
        closers += AutoCloseable { h.close() }
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val call = server.calls.single()
        assertFalse("Testamol" in call.body)
        assertEquals(listOf("default", "take", "snooze"), call.actions.filterIndexed { i, _ -> i % 2 == 0 })
        assertTrue(h.engine.ringing.value)
        server.emitAction(call.id, Notifier.ACTION_TAKE)
        waitFor("dose taken") { runBlocking { h.db.doses().pendingInSlot(mx(8, 0)).isEmpty() } }
        val dose = h.db.doses().range(mx(8, 0), mx(8, 1)).single()
        assertEquals(DoseStatus.TAKEN, dose.status)
        waitFor("closed") { call.id in server.closes }
        assertFalse(h.engine.ringing.value)

        h.at(20, 0)
        val evening = server.calls.last()
        server.emitAction(evening.id, Notifier.ACTION_SNOOZE)
        waitFor("snoozed") { runBlocking { h.db.doses().pendingInSlot(mx(20, 0)).single().nextAlertAt == mx(20, 10) } }
    }

    /** v0.7 over D-Bus: two people at 08:00 → two Notify calls with labels; Take on one logs only that person's. */
    @Test fun twoPeopleOverDbus() = runBlocking<Unit> {
        val h = Harness(mx(7, 0), notifier = notifier())
        closers += AutoCloseable { h.close() }
        h.repo.importPrescription(com.hazzatur.dosis.shared.importer.PrescriptionFile.parse(PeopleEngineTest.UNO))
        h.repo.savePerson(h.repo.person(com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID)!!.copy(name = "Persona Uno", label = "Uno"))
        val dos = h.repo.addPerson("Persona Dos", "Dos")
        h.repo.importPrescriptionInto(com.hazzatur.dosis.shared.importer.PrescriptionFile.parse(PeopleEngineTest.DOS), dos.id)
        h.at(8, 0)
        assertEquals(listOf("Uno · 08:00 · 2 due", "Dos · 08:00 · 1 due"), server.calls.map { it.summary })
        val (uno, two) = server.calls.toList()
        assertTrue(uno.id != two.id)
        assertEquals("Take all · Dos", two.actions[two.actions.indexOf("take") + 1])
        server.emitAction(two.id, Notifier.ACTION_TAKE)
        waitFor("Dos taken") { runBlocking { h.db.doses().pendingInSlot(mx(8, 0)).size == 2 } }
        waitFor("Dos closed") { two.id in server.closes }
        assertFalse(uno.id in server.closes, "Uno's notification stays")
    }

    /** Do Not Disturb over D-Bus: names-free even with names on, no sound. */
    @Test fun engineInhibitedOverDbus() = runBlocking<Unit> {
        server.inhibited = true
        val h = Harness(mx(7, 0), notifier = notifier())
        closers += AutoCloseable { h.close() }
        h.import(TWICE_DAILY)
        h.prefs.setNotificationNames(true)
        h.at(8, 0)
        assertFalse("Testamol" in server.calls.single().body)
        assertEquals(0, h.sound.starts)
        assertEquals(0, h.raises)
    }
}
