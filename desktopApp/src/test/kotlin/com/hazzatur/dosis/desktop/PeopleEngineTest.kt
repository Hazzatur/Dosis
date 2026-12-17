package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.desktop.engine.PersonSlots
import com.hazzatur.dosis.desktop.engine.ResourceTexts
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.reminders.RingScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * v0.7 multi-person on the desktop engine (plan §5.4, DECIDED 5): one D-Bus notification per (minute, person), each
 * with its label and its own Take that logs exactly the ids it shows; refused Take → re-post, no silence; scoped to
 * the people this computer rings for. Synthetic people only ("Persona Uno", "Persona Dos").
 */
class PeopleEngineTest {
    private val log = mutableListOf<String>()
    private var h: Harness? = null

    @Before fun captureLog() { Log.sink = { synchronized(log) { log += it } } }

    @After fun tearDown() {
        h?.close()
        Log.sink = { System.err.println(it) }
        synchronized(log) {
            assertTrue(log.none { l -> listOf("Testamol", "Placebina", "Vitaminex", "Persona").any { it in l } }, "health data in log: $log")
        }
    }

    private fun harness(sync: FakeSync? = null) = Harness(mx(7, 0), sync = sync).also { h = it }

    /** Uno (the default person, named) has Testamol + Placebina, Dos has Vitaminex: all at 08:00 and 20:00. */
    private suspend fun Harness.household(): String {
        repo.importPrescription(PrescriptionFile.parse(UNO))
        repo.savePerson(repo.person(PersonEntity.DEFAULT_ID)!!.copy(name = "Persona Uno", label = "Uno"))
        val dos = repo.addPerson("Persona Dos", "Dos")
        repo.importPrescriptionInto(PrescriptionFile.parse(DOS), dos.id)
        return dos.id
    }

    private suspend fun Harness.slot(h: Int): List<DoseEntity> = db.doses().range(mx(h, 0), mx(h, 0) + 1)

    private suspend fun Harness.dose(name: String, hour: Int = 8): DoseEntity {
        val med = db.medications().all().single { it.name == name }
        return slot(hour).single { it.medicationId == med.id }
    }

    private fun FakeNotifier.Shown.take(): String = notice.actions.single { it.first == Notifier.ACTION_TAKE }.second

    @Test fun twoPeopleSameMinuteGetTwoNotificationsWithLabels() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.at(8, 0)
        assertEquals(2, h.fake.shown.size, "one notification per (minute, person)")
        val (uno, dos) = h.fake.shown
        assertNotEquals(uno.id, dos.id)
        assertEquals("Uno · 08:00 · 2 due", uno.notice.summary, "people in display order, default first")
        assertEquals("Dos · 08:00 · 1 due", dos.notice.summary)
        assertEquals("Take all · Uno", uno.take())
        assertEquals("Take all · Dos", dos.take())
        assertEquals("Open Dosis", uno.notice.body, "names stay off by default, the label is always on")
        assertEquals(1, h.sound.starts, "one sound for the minute")
        h.at(8, 0)
        assertEquals(2, h.fake.shown.size, "no second alert in the same minute")
    }

    @Test fun namesOnShowOnlyThatPersonsMedicines() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.prefs.setNotificationNames(true)
        h.at(8, 0)
        val (uno, dos) = h.fake.shown
        assertEquals(listOf("Testamol", "Placebina"), uno.notice.body.lines().sorted().reversed())
        assertEquals("Vitaminex", dos.notice.body)
    }

    @Test fun takeLogsExactlyTheShownIdsAndLeavesTheOtherPerson() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.at(8, 0)
        val (uno, dos) = h.fake.shown
        h.clock.set(8, 2)
        h.engine.handleAction(dos.id, Notifier.ACTION_TAKE)
        assertEquals(DoseStatus.TAKEN, h.dose("Vitaminex").status)
        assertEquals(DoseStatus.PLANNED, h.dose("Testamol").status, "one tap never logs two people's doses")
        assertEquals(DoseStatus.PLANNED, h.dose("Placebina").status)
        assertTrue(dos.id in h.fake.closed)
        assertFalse(uno.id in h.fake.closed, "the other person's notification stays")
        assertFalse(h.engine.ringing.value, "a successful Take silences")
        h.at(8, 3)
        assertFalse(uno.id in h.fake.closed, "Uno still pending: still shown")
        assertEquals(2, h.fake.shown.size, "nothing re-posted")
        h.engine.handleAction(uno.id, Notifier.ACTION_TAKE)
        assertTrue(h.slot(8).all { it.status == DoseStatus.TAKEN })
        assertTrue(uno.id in h.fake.closed)
    }

    @Test fun takeCarriesOnlyTheShownIdsEvenWhenTheSlotGrew() = runBlocking<Unit> {
        val h = harness()
        h.household()
        // Placebina logged early, so Uno's 08:00 notification shows Testamol only.
        val previous = h.repo.takeShown(listOf(h.dose("Placebina").id))!!
        h.at(8, 0)
        val uno = h.fake.shown.first()
        assertEquals("Uno · 08:00 · 1 due", uno.notice.summary)
        // Undone on another device after the notification was shown: Take must not log what it didn't show.
        h.repo.restore(previous)
        assertEquals(DoseStatus.PLANNED, h.dose("Placebina").status)
        h.engine.handleAction(uno.id, Notifier.ACTION_TAKE)
        assertEquals(DoseStatus.TAKEN, h.dose("Testamol").status)
        assertEquals(DoseStatus.PLANNED, h.dose("Placebina").status, "not shown, not logged")
    }

    @Test fun refusedTakeLogsNothingKeepsRingingAndReposts() = runBlocking<Unit> {
        val h = harness()
        val dosId = h.household()
        h.at(8, 0)
        val uno = h.fake.shown.first()
        assertTrue(h.engine.ringing.value)
        // Placebina moved to Dos on another device: Uno's notification now shows two people's doses.
        assertTrue(h.repo.movePerson(h.db.medications().all().single { it.name == "Placebina" }.id, dosId))
        h.engine.handleAction(uno.id, Notifier.ACTION_TAKE)
        assertTrue(h.slot(8).all { it.status == DoseStatus.PLANNED }, "refused: nothing written")
        assertFalse(uno.id in h.fake.closed, "refused: not closed")
        assertTrue(h.engine.ringing.value, "refused: no silence")
        val again = h.fake.shown.last()
        assertEquals(uno.id, again.replaces, "re-posted in place")
        assertTrue(again.notice.body.startsWith("NOT LOGGED"), again.notice.body)
        assertEquals("Uno · 08:00 · 1 due", again.notice.summary, "Uno's doses as they are now")
        // The re-posted notification carries Uno's current ids: its Take now works.
        h.engine.handleAction(uno.id, Notifier.ACTION_TAKE)
        assertEquals(DoseStatus.TAKEN, h.dose("Testamol").status)
        assertEquals(DoseStatus.PLANNED, h.dose("Placebina").status)
        assertFalse(h.engine.ringing.value)
    }

    @Test fun snoozeIsPerPerson() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.settings.setSnooze(30)
        h.at(8, 0)
        val (uno, dos) = h.fake.shown
        h.engine.handleAction(dos.id, Notifier.ACTION_SNOOZE)
        assertEquals(mx(8, 30), h.dose("Vitaminex").nextAlertAt)
        assertEquals(mx(8, 10), h.dose("Testamol").nextAlertAt, "Uno keeps its re-alert")
        assertTrue(dos.id in h.fake.closed)
        assertFalse(uno.id in h.fake.closed)
        // 08:10: only Uno re-alerts; Dos stays quiet until 08:30.
        h.at(8, 10)
        assertEquals(3, h.fake.shown.size)
        assertEquals("Again · Uno · 08:00 · 2 due", h.fake.shown.last().notice.summary)
        h.at(8, 30)
        assertTrue(h.fake.shown.last().notice.summary.endsWith("Dos · 08:00 · 1 due"))
    }

    @Test fun mutedPersonDoesNotRingHereButIsBookkept() = runBlocking<Unit> {
        val h = harness(FakeSync(connected = true))
        val dosId = h.household()
        h.settings.setRingMuted(dosId, true)
        h.at(8, 0)
        assertEquals(listOf("Uno · 08:00 · 2 due"), h.fake.shown.map { it.notice.summary })
        assertEquals(1, h.dose("Vitaminex").alertCount, "bookkept: un-muting never replays")
        // Muting Uno while it rings: its notification goes and the sound stops (RT H8).
        val uno = h.fake.shown.single()
        h.settings.setRingMuted(PersonEntity.DEFAULT_ID, true)
        h.at(8, 1)
        assertTrue(uno.id in h.fake.closed)
        assertFalse(h.engine.ringing.value)
    }

    @Test fun staleOrDisconnectedSyncRingsForEveryone() = runBlocking<Unit> {
        val sync = FakeSync(connected = false)
        val h = harness(sync)
        val dosId = h.household()
        h.settings.setRingMuted(dosId, true)
        h.at(8, 0)
        assertEquals(2, h.fake.shown.size, "fail-open: not connected → everyone rings")
        assertEquals(RingScope.ALL.isAll, h.repo.currentRingScope().isAll)
        sync.connected = true
        assertFalse(h.repo.currentRingScope().ringsFor(dosId))
        assertTrue(h.repo.currentRingScope().ringsFor(PersonEntity.DEFAULT_ID))
    }

    @Test fun takenElsewhereClosesOnlyThatPerson() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.at(8, 0)
        val (uno, dos) = h.fake.shown
        h.repo.takeShown(listOf(h.dose("Vitaminex").id))
        h.at(8, 1)
        assertTrue(dos.id in h.fake.closed)
        assertFalse(uno.id in h.fake.closed)
        assertTrue(h.engine.ringing.value, "Uno is still due: keeps ringing")
        h.repo.takeShown(h.slot(8).filter { it.status == DoseStatus.PLANNED }.map { it.id })
        h.at(8, 2)
        assertTrue(uno.id in h.fake.closed)
        assertFalse(h.engine.ringing.value)
    }

    @Test fun dosesThatChangePersonWhileShownAreShownForTheirNewPerson() = runBlocking<Unit> {
        // G1.9: a sync (e.g. the v0.7 full re-pull) moves the medicines of a shown notification to another person.
        val h = harness()
        h.household()
        h.at(8, 0)
        val (uno, _) = h.fake.shown
        val tres = h.repo.addPerson("Persona Tres", "Tres")
        for (m in h.db.medications().all().filter { it.personId == PersonEntity.DEFAULT_ID }) h.db.medications().upsert(m.copy(personId = tres.id))
        h.at(8, 1)
        assertTrue(uno.id in h.fake.closed, "Uno has nothing left")
        val moved = h.fake.shown.last()
        assertEquals("Tres · 08:00 · 2 due", moved.notice.summary, "re-homed, not lost")
        assertTrue(moved.notice.suppressSound && !moved.notice.soundHint, "silently: the sound, if any, already plays")
        assertTrue(h.engine.ringing.value)
    }

    @Test fun aSnoozedPersonIsNotBroughtBackWhenAnotherPersonIsHandled() = runBlocking<Unit> {
        val h = harness()
        h.household()
        h.at(8, 0)
        val (uno, dos) = h.fake.shown
        h.engine.handleAction(dos.id, Notifier.ACTION_SNOOZE)
        h.repo.takeShown(h.slot(8).filter { it.status == DoseStatus.PLANNED && it.id != h.dose("Vitaminex").id }.map { it.id })
        h.at(8, 1)
        assertTrue(uno.id in h.fake.closed)
        assertEquals(2, h.fake.shown.size, "Dos stays snoozed: nothing new is shown")
    }

    @Test fun groupingOrderAndUnknownPeople() {
        val people = listOf(
            PersonEntity(id = "person-b", name = "B", label = "Bee", sortOrder = 2, updatedAt = 0, updatedBy = "t"),
            PersonEntity(id = PersonEntity.DEFAULT_ID, updatedAt = 0, updatedBy = "t"),
            PersonEntity(id = "person-a", name = "A", label = "Ay", sortOrder = 1, updatedAt = 0, updatedBy = "t"),
        )
        val med = { id: String, p: String -> com.hazzatur.dosis.shared.db.MedicationEntity(id = id, prescriptionId = "rx", name = "x", scheduleJson = "{}", createdAt = 0, updatedAt = 0, updatedBy = "t", personId = p) }
        val meds = listOf(med("m0", PersonEntity.DEFAULT_ID), med("ma", "person-a"), med("mb", "person-b"), med("mz", "person-zzz")).associateBy { it.id }
        val dose = { m: String -> DoseEntity(id = "$m@1", medicationId = m, plannedAt = 1, updatedAt = 0, updatedBy = "t") }
        val groups = PersonSlots.group(listOf(dose("mgone"), dose("mz"), dose("mb"), dose("ma"), dose("m0")), meds, people)
        assertEquals(listOf(PersonEntity.DEFAULT_ID, "person-a", "person-b", "person-zzz", PersonSlots.UNKNOWN_KEY), groups.map { it.key })
        val numbered = { n: Int -> "Person $n" }
        assertEquals(listOf("Person 1", "Ay", "Bee", "?", "?"), groups.map { PersonSlots.label(it, people, numbered) })
        assertFalse(PersonSlots.single(people))
        assertTrue(PersonSlots.single(listOf(PersonEntity.DEFAULT)))
        assertEquals(null, PersonSlots.personIdOf(PersonSlots.UNKNOWN_KEY))
    }

    @Test fun realTextsInEnglishAndSpanish() = runBlocking<Unit> {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val en = ResourceTexts()
            assertEquals("Uno · 8:00 · 2 medicines", en.personTitle("Uno", 2, "8:00"))
            assertEquals("Uno · 8:00 · 1 medicine", en.personTitle("Uno", 1, "8:00"))
            assertEquals("Take all · Uno", en.takeAllPerson("Uno"))
            assertEquals("Person 1", en.numbered(1))
            assertEquals("Not logged. Open Dosis to choose whose dose it is.", en.takeRefused())
            Locale.setDefault(Locale.forLanguageTag("es-MX"))
            val es = ResourceTexts()
            assertEquals("Uno · 8:00 · 2 medicinas", es.personTitle("Uno", 2, "8:00"))
            assertEquals("Tomar todas · Uno", es.takeAllPerson("Uno"))
            assertEquals("Persona 1", es.numbered(1))
            assertEquals("No se registró. Abre Dosis para elegir de quién es la dosis.", es.takeRefused())
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun unnamedDefaultPersonShowsTheNumberedLabelNeverMe() = runBlocking<Unit> {
        val h = harness()
        h.import(TWICE_DAILY)
        h.at(8, 0)
        val n = h.fake.shown.single().notice
        assertEquals("Person 1 · 08:00 · 1 due", n.summary)
        assertNotNull(n.actions.singleOrNull { it.second == "Take all" }, "one person: v0.6 words")
    }

    companion object {
        val UNO = """
        {
          "prescription": { "title": "Synthetic Uno" },
          "medications": [
            { "name": "Testamol", "strength": "500 mg", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14", "times": ["08:00", "20:00"] }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } },
            { "name": "Placebina", "strength": "10 mg", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14", "times": ["08:00", "20:00"] }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } }
          ]
        }
        """.trimIndent()

        val DOS = """
        {
          "prescription": { "title": "Synthetic Dos" },
          "medications": [
            { "name": "Vitaminex", "strength": "1000 UI", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14", "times": ["08:00", "20:00"] }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } }
          ]
        }
        """.trimIndent()
    }
}
