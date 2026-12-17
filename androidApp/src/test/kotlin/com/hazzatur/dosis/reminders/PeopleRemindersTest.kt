package com.hazzatur.dosis.reminders

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v0.7 ringing per person (plan §5.2, §10 "R"): one notification per (minute, person), Take logs exactly the shown ids,
 * a refused Take keeps ringing, per-person alarm Take keeps the other person's notification, RT H6 fallback + retry,
 * scoped clean-up. Synthetic data only.
 */
class PeopleRemindersTest {

    private val t8 = 1_800_000_000_000L - 1_800_000_000_000L % 60_000L
    private val t750 = t8 - 10 * 60_000L

    private val uno = PersonEntity(id = "person-uno", name = "Persona Uno", label = "Uno", sortOrder = 1, updatedAt = 1, updatedBy = "d")
    private val dos = PersonEntity(id = "person-dos", name = "Persona Dos", label = "Dos", sortOrder = 2, updatedAt = 1, updatedBy = "d")
    private val people = listOf(PersonEntity.DEFAULT, uno, dos)

    private fun med(id: String, name: String, person: String, instructions: String = "") = MedicationEntity(
        id = id, name = name, strength = "75 mg", instructions = instructions, scheduleJson = "{}",
        createdAt = 1, updatedAt = 1, updatedBy = "d", personId = person,
    )

    private val testamolUno = med("m-testamol-uno", "Testamol", uno.id, instructions = "with food")
    private val placebinaUno = med("m-placebina-uno", "Placebina", uno.id)
    private val testamolDos = med("m-testamol-dos", "Testamol", dos.id)
    private val meds = listOf(testamolUno, placebinaUno, testamolDos).associateBy { it.id }

    private fun dose(m: MedicationEntity, at: Long, alertCount: Int = 1, nextAlertAt: Long? = at + 600_000) = DoseEntity(
        id = "${m.id}@${at / 1000}", medicationId = m.id, plannedAt = at, alertCount = alertCount, nextAlertAt = nextAlertAt,
        updatedAt = 1, updatedBy = "d",
    )

    // ------------------------------------------------------------------ fakes

    /** A tiny dose store with the repository's take/snooze rules (one person per take, scope on reads). */
    private inner class FakeRepo(doses: List<DoseEntity>, var scope: RingScope = RingScope.ALL) {
        val rows = doses.associateBy { it.id }.toMutableMap()
        val takeCalls = mutableListOf<List<String>>()
        val snoozed = mutableListOf<Pair<Long, String?>>()

        fun pending(slot: Long) = rows.values.filter { it.plannedAt == slot && it.status == DoseStatus.PLANNED && !it.deleted }
        fun scoped(slot: Long) = pending(slot).filter { scope.ringsFor(meds[it.medicationId]) }

        fun takeShown(ids: List<String>): List<DoseEntity>? {
            takeCalls += ids
            val found = ids.mapNotNull { rows[it] }
            if (found.map { meds[it.medicationId]?.personId }.toSet().size > 1) return null
            val p = found.filter { it.status == DoseStatus.PLANNED }
            p.forEach { rows[it.id] = it.copy(status = DoseStatus.TAKEN, nextAlertAt = null) }
            return p
        }

        fun takeAllInSlotOrNull(slot: Long): List<DoseEntity>? {
            val p = pending(slot)
            if (p.map { meds[it.medicationId]?.personId }.toSet().size > 1) return null
            return takeShown(p.map { it.id })
        }

        fun snooze(slot: Long, personId: String?) {
            snoozed += slot to personId
            scoped(slot).filter { personId == null || meds[it.medicationId]?.personId == personId }
                .forEach { rows[it.id] = it.copy(nextAlertAt = slot + 600_000) }
        }
    }

    private fun legacy(slot: Long): Pair<Long, String?> = slot to null

    private class Posted(val group: PersonGroup, val silent: Boolean, val refused: Boolean)

    private class FakeShade : SlotNotifier {
        val shown = linkedMapOf<Pair<Long, String?>, Posted>()
        val cancelled = mutableListOf<Pair<Long, String?>>()
        var failFor: String? = null
        override fun visible() = shown.map { (k, v) -> VisibleSlot(k.first, k.second, v.group.doses.map { it.id }) }
        override suspend fun show(
            plannedAt: Long, group: PersonGroup, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
            isRealert: Boolean, silent: Boolean, refused: Boolean,
        ) {
            if (group.key == failFor) throw IllegalStateException("boom")
            shown[plannedAt to group.key] = Posted(group, silent, refused)
        }
        override fun cancel(plannedAt: Long, key: String?) {
            cancelled += plannedAt to key
            shown.remove(plannedAt to key)
        }
        fun keys(slot: Long) = shown.keys.filter { it.first == slot }.map { it.second }
    }

    private fun poster(repo: FakeRepo, shade: FakeShade, superseded: Boolean = false) = PersonSlotPoster(
        object : SlotData {
            override suspend fun scopedPending(plannedAt: Long) = repo.scoped(plannedAt)
            override suspend fun meds() = meds
            override suspend fun people() = people
            override suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long) = superseded
        },
        shade,
        now = { t8 + 60_000 },
    )

    /** Notification and alarm-page operations wired like the app: the scheduler parts go through [poster]. */
    private inner class Ops(val repo: FakeRepo, val poster: PersonSlotPoster, var alarmRinging: Boolean = true) : DoseActions.Ops {
        var silenced = 0
        var reconciled = 0
        override suspend fun takeShown(ids: List<String>) = repo.takeShown(ids)
        override suspend fun takeAllInSlotOrNull(plannedAt: Long) = repo.takeAllInSlotOrNull(plannedAt)
        override suspend fun snooze(plannedAt: Long, minutes: Int, personId: String?) = repo.snooze(plannedAt, personId)
        override suspend fun snoozeMinutes() = 10
        override fun silence() { silenced++ }
        override suspend fun refreshSlot(plannedAt: Long, drop: Collection<String>, dropAll: Boolean) = poster.refresh(plannedAt, drop.toSet(), dropAll)
        override suspend fun repostRefused(plannedAt: Long, personKey: String?) = poster.repostRefused(plannedAt, personKey, alarmRinging)
        override suspend fun reconcile() { reconciled++; poster.clearStale() }
    }

    private val englishTexts = object : SlotTexts {
        override fun title(count: Int, time: String, label: String) = "$label · $time · $count " + if (count == 1) "medicine" else "medicines"
        override fun publicTitle(label: String) = "Medicine reminder · $label"
        override fun takeAll(single: Boolean, label: String) = if (single) "Take all" else "Take all · $label"
        override fun numbered(n: Int) = "Person $n"
        override fun amount(med: MedicationEntity) = "1 tablet"
    }

    private fun sameMinute() = listOf(dose(testamolUno, t8), dose(placebinaUno, t8), dose(testamolDos, t8))

    // ------------------------------------------------------------------ posting

    @Test fun twoPeopleInTheSameMinuteGetTwoNotificationsWithDistinctIntents() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        poster(repo, shade).post(t8, meds, people, isRealert = false, silent = false)

        assertEquals(listOf<String?>(uno.id, dos.id), shade.keys(t8), "one per person, in display order")
        assertEquals(setOf("m-testamol-uno@${t8 / 1000}", "m-placebina-uno@${t8 / 1000}"), shade.shown.getValue(t8 to uno.id).group.doses.map { it.id }.toSet())
        assertEquals(listOf("m-testamol-dos@${t8 / 1000}"), shade.shown.getValue(t8 to dos.id).group.doses.map { it.id })
        assertTrue(legacy(t8) in shade.cancelled, "the person-free notification is replaced")

        // Same notification id per minute, a tag per person; PendingIntents differ by data URI.
        assertEquals("slot:${uno.id}", SlotContent.tagOf(uno.id))
        assertNotEquals(SlotContent.tagOf(uno.id), SlotContent.tagOf(dos.id))
        assertEquals("slot", SlotContent.tagOf(null))
        assertEquals(uno.id, SlotContent.keyOfTag("slot:${uno.id}"))
        assertNull(SlotContent.keyOfTag("slot"))
        assertNull(SlotContent.keyOfTag("sound_missing"))
        val uris = listOf(uno.id, dos.id, PersonSlots.UNKNOWN_KEY).flatMap { k ->
            listOf(DoseActionReceiver.ACTION_TAKE_ALL, DoseActionReceiver.ACTION_SNOOZE).map { DoseActions.dataUri(t8, k, it) }
        }
        assertEquals(uris.size, uris.toSet().size, "distinct PendingIntents: $uris")
        assertEquals("dosis://slot/$t8/${DoseActionReceiver.ACTION_TAKE_ALL}", DoseActions.dataUri(t8, null, DoseActionReceiver.ACTION_TAKE_ALL), "v0.6 form kept")
        assertFalse(DoseActions.dataUri(t8, PersonSlots.UNKNOWN_KEY, "x").contains("?"), "the unknown key never starts a query")
    }

    @Test fun groupsFollowPeopleOrderThenUnknownIdsThenUnknownMedicines() {
        val ghost = med("m-ghost", "Testamol", "person-not-here")
        val all = meds + (ghost.id to ghost)
        val doses = listOf(dose(testamolDos, t8), dose(ghost, t8), DoseEntity("lost@1", "m-lost", t8, updatedAt = 1, updatedBy = "d"), dose(testamolUno, t8))
        val groups = PersonSlots.group(doses, all, listOf(dos, uno, PersonEntity.DEFAULT))
        assertEquals(listOf(uno.id, dos.id, "person-not-here", PersonSlots.UNKNOWN_KEY), groups.map { it.key })
        assertNull(groups[2].person, "an id unknown here shows \"?\"")
        assertNull(PersonSlots.personIdOf(PersonSlots.UNKNOWN_KEY))
        assertEquals(uno.id, PersonSlots.personIdOf(uno.id))
    }

    @Test fun contentCarriesTheShownIdsAndThePublicVersionHasNoMedicineNames() {
        val group = PersonGroup(uno.id, uno, listOf(dose(testamolUno, t8), dose(placebinaUno, t8)))
        val c = SlotContent.of(t8, "8:00", group, people, meds, englishTexts)
        assertEquals(group.doses.map { it.id }, c.ids, "Take carries exactly the shown ids")
        assertEquals("slot:${uno.id}", c.tag)
        assertEquals(Notifications.slotNotificationId(t8), c.id)
        assertEquals("Uno · 8:00 · 2 medicines", c.title)
        assertEquals("Medicine reminder · Uno", c.publicTitle)
        for (m in meds.values) {
            assertFalse(c.publicTitle.contains(m.name), "public version must not name medicines")
            assertFalse(c.publicTitle.contains(m.strength))
        }
        assertTrue(c.hasTips)
        assertEquals("Take all · Uno", c.takeLabel, "2+ people: the label names the person")
        assertTrue(c.lines.all { it.startsWith("Testamol") || it.startsWith("Placebina") })
    }

    @Test fun withOnePersonTheTakeButtonIsTheV06One() {
        val onlyDefault = listOf(PersonEntity.DEFAULT, dos.copy(deleted = true))
        val m = med("m1", "Testamol", PersonEntity.DEFAULT_ID)
        val group = PersonGroup(PersonEntity.DEFAULT_ID, PersonEntity.DEFAULT, listOf(dose(m, t8)))
        val c = SlotContent.of(t8, "8:00", group, onlyDefault, mapOf(m.id to m), englishTexts)
        assertEquals("Take all", c.takeLabel)
        assertEquals("Person 1 · 8:00 · 1 medicine", c.title, "the label always shows; never \"Me\"")
        assertEquals("Medicine reminder · Person 1", c.publicTitle)
        val unknown = SlotContent.of(t8, "8:00", PersonGroup(PersonSlots.UNKNOWN_KEY, null, listOf(dose(m, t8))), onlyDefault, mapOf(m.id to m), englishTexts)
        assertEquals("? · 8:00 · 1 medicine", unknown.title)
    }

    // ------------------------------------------------------------------ Take from a notification

    @Test fun takeLogsExactlyTheShownIdsAndClearsOnlyThatPerson() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        val ops = Ops(repo, p)
        val shownIds = shade.shown.getValue(t8 to uno.id).group.doses.map { it.id }

        assertTrue(DoseActions.take(t8, uno.id, shownIds, ops))
        assertEquals(listOf(shownIds), repo.takeCalls, "exactly the shown ids")
        assertEquals(DoseStatus.PLANNED, repo.rows.getValue("m-testamol-dos@${t8 / 1000}").status, "Dos untouched")
        assertEquals(1, ops.silenced)
        assertEquals(listOf<String?>(dos.id), shade.keys(t8), "Dos's notification stays")
        assertTrue(shade.shown.getValue(t8 to dos.id).silent, "re-posted silently")
    }

    @Test fun aRefusedTakeKeepsTheNotificationAndDoesNotSilence() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        val ops = Ops(repo, p, alarmRinging = false)
        shade.cancelled.clear()

        // A stale notification whose ids now span two people (e.g. a medicine moved meanwhile).
        val mixed = listOf("m-testamol-uno@${t8 / 1000}", "m-testamol-dos@${t8 / 1000}")
        assertFalse(DoseActions.take(t8, uno.id, mixed, ops))
        assertEquals(0, ops.silenced, "refused: keep ringing")
        assertTrue(shade.cancelled.isEmpty(), "refused: nothing cancelled")
        assertTrue(repo.rows.values.all { it.status == DoseStatus.PLANNED }, "nothing written")
        val unoNow = shade.shown.getValue(t8 to uno.id)
        assertTrue(unoNow.refused, "it says it was not logged")
        assertFalse(unoNow.silent, "with sound while the alarm doesn't ring")
        assertFalse(shade.shown.getValue(t8 to dos.id).refused)
        assertTrue(shade.shown.getValue(t8 to dos.id).silent)

        // While the alarm service rings, the re-post stays silent (the alarm is the sound).
        val ringingOps = Ops(repo, p, alarmRinging = true)
        DoseActions.take(t8, uno.id, mixed, ringingOps)
        assertTrue(shade.shown.getValue(t8 to uno.id).silent)
        assertEquals(0, ringingOps.silenced)
    }

    @Test fun aPreUpgradeNotificationWithoutIdsUsesTheGuardedTake() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        shade.shown[t8 to null] = Posted(PersonGroup("x", null, emptyList()), silent = false, refused = false) // the v0.6 one
        val ops = Ops(repo, poster(repo, shade), alarmRinging = false)

        assertFalse(DoseActions.take(t8, null, null, ops), "a mixed slot is refused")
        assertEquals(0, ops.silenced)
        assertTrue(repo.rows.values.all { it.status == DoseStatus.PLANNED })
        assertEquals(listOf<String?>(uno.id, dos.id), shade.keys(t8), "replaced by per-person notifications, both marked")
        assertTrue(shade.shown.values.all { it.refused })

        // One person only: the legacy take works as in v0.6.
        val single = FakeRepo(listOf(dose(testamolUno, t8)))
        val shade2 = FakeShade()
        shade2.shown[t8 to null] = Posted(PersonGroup("x", null, emptyList()), silent = false, refused = false)
        val ops2 = Ops(single, poster(single, shade2))
        assertTrue(DoseActions.take(t8, null, null, ops2))
        assertEquals(1, ops2.silenced)
        assertTrue(shade2.shown.isEmpty())
    }

    @Test fun snoozeFromOnePersonsNotificationKeepsTheOther() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        val ops = Ops(repo, p)
        DoseActions.snooze(t8, dos.id, ops)
        assertEquals(listOf<Pair<Long, String?>>(t8 to dos.id), repo.snoozed)
        assertEquals(listOf<String?>(uno.id), shade.keys(t8))

        DoseActions.snooze(t8, null, ops)
        assertEquals(t8 to null, repo.snoozed.last(), "person-free: the whole slot")
        assertTrue(shade.keys(t8).isEmpty())
    }

    // ------------------------------------------------------------------ alarm page

    @Test fun alarmSectionsGroupEveryRingingSlotByPerson() {
        val pending = mapOf(t750 to listOf(dose(testamolDos, t750)), t8 to listOf(dose(testamolUno, t8), dose(placebinaUno, t8), dose(testamolDos, t8)))
        val sections = AlarmSections.build(pending, meds, people)
        assertEquals(listOf(uno.id, dos.id), sections.map { it.key })
        assertEquals(listOf(t8), sections[0].slots)
        assertEquals(listOf(t750, t8), sections[1].slots, "Dos's snoozed 7:50 and 8:00 are one section")
        assertEquals(1, sections[1].meds.size, "one line per medicine")
        assertEquals(2, sections[1].ids.size, "but Take logs both doses")
    }

    @Test fun perPersonAlarmTakeOnALastAlertSlotLeavesTheOtherPersonsNotification() = runTest {
        // Last alert: no re-alert is left, so a lost notification would never come back (RT C4).
        val doses = listOf(dose(testamolUno, t8, alertCount = 4, nextAlertAt = null), dose(testamolDos, t8, alertCount = 4, nextAlertAt = null))
        val repo = FakeRepo(doses)
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = true, silent = true)
        val ops = Ops(repo, p)
        val sections = AlarmSections.build(mapOf(t8 to repo.scoped(t8)), meds, people)

        assertTrue(AlarmActions.take(sections.first { it.key == uno.id }, ops))
        assertEquals(1, ops.silenced, "the first successful tap silences")
        assertEquals(listOf<String?>(dos.id), shade.keys(t8), "Dos's notification is still posted")
        assertEquals(DoseStatus.PLANNED, repo.rows.getValue("m-testamol-dos@${t8 / 1000}").status)
        val rest = AlarmSections.build(mapOf(t8 to repo.scoped(t8)), meds, people)
        assertEquals(listOf(dos.id), rest.map { it.key }, "the page keeps Dos's section")

        // A refused section (ids now span two people) writes nothing and keeps ringing.
        val refusing = Ops(FakeRepo(doses), p)
        assertFalse(AlarmActions.take(AlarmSection("x", null, emptyList(), doses.map { it.id }, listOf(t8)), refusing))
        assertEquals(0, refusing.silenced)
    }

    @Test fun alarmSnoozeTheRestSnoozesOnlyThePeopleNotLogged() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        val ops = Ops(repo, p)
        val sections = AlarmSections.build(mapOf(t8 to repo.scoped(t8)), meds, people)
        AlarmActions.take(sections[0], ops)
        AlarmActions.snooze(listOf(sections[1]), listOf(t8), 10, ops)
        assertEquals(listOf<Pair<Long, String?>>(t8 to dos.id), repo.snoozed)
        assertTrue(shade.keys(t8).isEmpty())

        // Lines unreadable: snooze every ringing slot as a whole (v0.6).
        val repo2 = FakeRepo(sameMinute())
        AlarmActions.snooze(emptyList(), listOf(t750, t8), 10, Ops(repo2, poster(repo2, FakeShade())))
        assertEquals(listOf<Pair<Long, String?>>(t750 to null, t8 to null), repo2.snoozed)
    }

    @Test fun alarmTakeWithoutLinesIsGuardedPerSlot() = runTest {
        val repo = FakeRepo(sameMinute() + dose(testamolUno, t750))
        val ops = Ops(repo, poster(repo, FakeShade()))
        assertFalse(AlarmActions.takeSlots(listOf(t750, t8), ops), "the mixed 8:00 is refused")
        assertEquals(0, ops.silenced)
        assertEquals(DoseStatus.TAKEN, repo.rows.getValue("m-testamol-uno@${t750 / 1000}").status, "the single-person 7:50 is logged")
        assertTrue(repo.pending(t8).size == 3)
    }

    // ------------------------------------------------------------------ RT H6 and scope

    @Test fun collectDueAlertsThrowingPostsTheFallbackAndArmsARetry() = runTest {
        var fallbacks = 0
        var retries = 0
        var reconciles = 0
        assertFailsWith<IllegalStateException> {
            ReminderLogic.fireThenArm(
                work = { ReminderSafety.notifyOrFallback(notify = { throw IllegalStateException("db won't open") }, fallback = { fallbacks++ }) },
                armNext = { ReminderSafety.reconcileOrRetry(reconcile = { reconciles++; throw IllegalStateException("db won't open") }, armRetry = { retries++ }) },
            )
        }
        assertEquals(1, fallbacks, "the alarm fired, so something is due: plain notification")
        assertEquals(1, reconciles)
        assertEquals(1, retries, "inexact retry alarm armed")

        // A broken fallback never hides the original error, and a working path posts no fallback / arms no retry.
        val e = assertFailsWith<IllegalArgumentException> {
            ReminderSafety.notifyOrFallback(notify = { throw IllegalArgumentException("x") }, fallback = { throw IllegalStateException("y") })
        }
        assertEquals("x", e.message)
        ReminderSafety.notifyOrFallback(notify = {}, fallback = { fallbacks++ })
        ReminderSafety.reconcileOrRetry(reconcile = {}, armRetry = { retries++ })
        assertEquals(1, fallbacks)
        assertEquals(1, retries)
    }

    @Test fun dosesThatChangePersonWhileShownAreRepostedForTheirNewPeople() = runTest {
        // G1.9: a v0.6 phone updated to v0.7 rings "Person 1" (everything still on the default person); while it rings,
        // the full re-pull moves the medicines to Uno and Dos. The reminders must move with them, not vanish.
        val def = PersonEntity.DEFAULT_ID
        var current = meds.mapValues { it.value.copy(personId = def) }
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = PersonSlotPoster(
            object : SlotData {
                override suspend fun scopedPending(plannedAt: Long) = repo.scoped(plannedAt)
                override suspend fun meds() = current
                override suspend fun people() = people
                override suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long) = false
            },
            shade,
            now = { t8 + 60_000 },
        )
        p.post(t8, current, people, isRealert = false, silent = false)
        assertEquals(listOf<String?>(def), shade.keys(t8))

        current = meds // the re-pull: Testamol + Placebina are Uno's, the other Testamol is Dos's
        p.clearStale()
        assertEquals(setOf<String?>(uno.id, dos.id), shade.keys(t8).toSet(), "re-homed, not lost")
        assertTrue(shade.shown.values.all { it.silent }, "re-posted silently (the alarm, if any, is already ringing)")

        // A notification the user swiped away is not brought back by a later clean-up.
        shade.shown.remove(t8 to dos.id)
        p.clearStale()
        assertEquals(listOf<String?>(uno.id), shade.keys(t8))
    }

    @Test fun aSnoozedPersonIsNotBroughtBackWhenAnotherPersonIsHandled() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = false)
        repo.snooze(t8, dos.id)
        shade.cancel(t8, dos.id) // Snooze on Dos's notification: it goes
        repo.takeShown(repo.scoped(t8).filter { meds[it.medicationId]?.personId == uno.id }.map { it.id }) // Uno, elsewhere

        p.clearStale()
        assertTrue(shade.keys(t8).isEmpty(), "Uno's goes; Dos stays snoozed (rings again when the snooze ends)")

        // A notification that doesn't say which doses it shows (an older build) and lost all of them: re-home anyway.
        val legacyRepo = FakeRepo(sameMinute())
        val legacyShade = object : SlotNotifier by shade {
            override fun visible() = listOf(VisibleSlot(t8, "gone-person", null))
        }
        val posted = mutableListOf<String>()
        PersonSlotPoster(
            object : SlotData {
                override suspend fun scopedPending(plannedAt: Long) = legacyRepo.scoped(plannedAt)
                override suspend fun meds() = meds
                override suspend fun people() = people
                override suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long) = false
            },
            object : SlotNotifier by legacyShade {
                override suspend fun show(
                    plannedAt: Long, group: PersonGroup, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
                    isRealert: Boolean, silent: Boolean, refused: Boolean,
                ) { posted += group.key; assertTrue(silent) }
            },
            now = { t8 + 60_000 },
        ).clearStale()
        assertEquals(setOf(uno.id, dos.id), posted.toSet())
    }

    @Test fun mutingAPersonClearsOnlyTheirNotificationAndScopedSilence() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        shade.shown[t750 to null] = Posted(PersonGroup("x", null, emptyList()), silent = false, refused = false) // a plain fallback

        repo.scope = RingScope(connectedFresh = true, master = true, muted = setOf(dos.id), livePeople = setOf(uno.id, dos.id))
        p.clearStale(keepLegacyMinute = t750 / 60_000L)
        assertEquals(listOf<String?>(uno.id), shade.keys(t8), "Dos muted here: their notification goes")
        assertTrue(legacy(t750) in shade.shown, "the fallback of a failed fire stays for that fire")
        assertFalse(ReminderSafety.ringingHandled(longArrayOf(t8)) { repo.scoped(it) }, "Uno still rings")

        repo.scope = repo.scope.copy(muted = setOf(uno.id, dos.id))
        p.clearStale()
        assertTrue(shade.shown.isEmpty(), "nothing rings here: everything goes (the fallback too once its slot is empty)")
        assertTrue(ReminderSafety.ringingHandled(longArrayOf(t8)) { repo.scoped(it) }, "scoped: the alarm may stop")
        assertFalse(ReminderSafety.ringingHandled(LongArray(0)) { repo.scoped(it) }, "the test alarm is never stopped here")
        assertFalse(ReminderSafety.ringingHandled(longArrayOf(t8)) { throw IllegalStateException() }, "any error = keep ringing")

        // A stale sync rings for everyone again (fail-open): nothing is cleared.
        repo.scope = RingScope(connectedFresh = false, master = true, muted = setOf(uno.id, dos.id))
        p.post(t8, meds, people, isRealert = true, silent = false)
        p.clearStale()
        assertEquals(listOf<String?>(uno.id, dos.id), shade.keys(t8))
    }

    @Test fun nothingIsCancelledWhenReadsFailOrAPostFails() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        val p = poster(repo, shade)
        p.post(t8, meds, people, isRealert = false, silent = true)
        val broken = PersonSlotPoster(
            object : SlotData {
                override suspend fun scopedPending(plannedAt: Long): List<DoseEntity> = throw IllegalStateException("db")
                override suspend fun meds() = meds
                override suspend fun people() = people
                override suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long) = false
            },
            shade,
        )
        broken.clearStale()
        broken.refresh(t8)
        broken.repostRefused(t8, uno.id, alarmRinging = false)
        assertEquals(listOf<String?>(uno.id, dos.id), shade.keys(t8))

        // One person's post failing → the error goes up (postEach then posts the plain fallback); the other is posted.
        val shade2 = FakeShade().apply { failFor = uno.id }
        assertFailsWith<IllegalStateException> { poster(repo, shade2).post(t8, meds, people, isRealert = false, silent = false) }
        assertEquals(listOf<String?>(dos.id), shade2.keys(t8))
        assertFalse(legacy(t8) in shade2.cancelled, "the plain one is not cancelled when a person's post failed")
    }

    @Test fun supersededPeopleAreNotRepostedOnRefresh() = runTest {
        val repo = FakeRepo(sameMinute())
        val shade = FakeShade()
        poster(repo, shade).post(t8, meds, people, isRealert = false, silent = true)
        poster(repo, shade, superseded = true).refresh(t8)
        assertTrue(shade.keys(t8).isEmpty())
    }
}
