package com.hazzatur.dosis.reminders

import android.media.AudioManager
import com.hazzatur.dosis.reminders.ReminderLogic.RingOutcome
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ReminderLogicTest {

    /** Records what was posted; throws for the slots in [failing] (and their fallback for [fallbackFails]). */
    private class FakePoster(val failing: Set<Long>, val fallbackFails: Set<Long> = emptySet()) : ReminderLogic.SlotPoster {
        val posted = mutableListOf<Long>()
        val fallbacks = mutableListOf<Long>()
        override suspend fun post(plannedAt: Long) {
            if (plannedAt in failing) throw java.util.UnknownFormatConversionException("d")
            posted += plannedAt
        }
        override suspend fun postFallback(plannedAt: Long) {
            if (plannedAt in fallbackFails) throw IllegalStateException("broken too")
            fallbacks += plannedAt
        }
    }

    @Test fun fireArmsNextAlarmWhenAPostThrows() = runTest {
        val poster = FakePoster(failing = setOf(2L))
        val errors = mutableListOf<Throwable>()
        var armed = 0
        ReminderLogic.fireThenArm(
            work = { ReminderLogic.postEach(listOf(1L, 2L, 3L), poster) { errors += it } },
            armNext = { armed++ },
        )
        assertEquals(listOf(1L, 3L), poster.posted, "the other slots are still posted")
        assertEquals(listOf(2L), poster.fallbacks, "the failed slot gets the plain notification")
        assertEquals(1, errors.size)
        assertEquals(1, armed)
    }

    @Test fun aBrokenFallbackStopsNothing() = runTest {
        val poster = FakePoster(failing = setOf(1L, 2L), fallbackFails = setOf(1L))
        var armed = false
        ReminderLogic.fireThenArm(work = { ReminderLogic.postEach(listOf(1L, 2L, 3L), poster) }, armNext = { armed = true })
        assertEquals(listOf(3L), poster.posted)
        assertEquals(listOf(2L), poster.fallbacks)
        assertTrue(armed)
    }

    @Test fun nextAlarmIsArmedWhenTheWorkThrows() = runTest {
        var armed = false
        assertFailsWith<IllegalStateException> {
            ReminderLogic.fireThenArm(work = { error("database closed") }, armNext = { armed = true })
        }
        assertTrue(armed)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun nextAlarmIsArmedWhenTheReceiverBudgetCancels() = runTest {
        var armed = false
        val job = launch {
            // armNext suspends too (the real reconcile takes a mutex): it must still complete after cancellation.
            ReminderLogic.fireThenArm(work = { awaitCancellation() }, armNext = { delay(10); armed = true })
        }
        runCurrent()
        job.cancel()
        job.join()
        assertTrue(armed)
    }

    @Test fun fallbackTextHasNoPlaceholders() {
        for (lang in listOf("en", "es", "fr", "")) {
            val (title, text) = ReminderLogic.fallbackText(lang)
            for (s in listOf(title, text)) {
                assertTrue(s.isNotBlank())
                assertFalse('%' in s || '$' in s || '{' in s, "no placeholder in \"$s\"")
            }
        }
        assertNotEquals(ReminderLogic.fallbackText("en"), ReminderLogic.fallbackText("es"))
        assertEquals(ReminderLogic.fallbackText("en"), ReminderLogic.fallbackText("de"), "unknown languages get English")
    }

    @Test fun focusFailedOnApi37Reposts() {
        val failed = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        val granted = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val delayed = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        assertEquals(RingOutcome.RING_AND_REPOST, ReminderLogic.ringOutcome(37, failed, playerStarted = true))
        assertEquals(RingOutcome.RING_AND_REPOST, ReminderLogic.ringOutcome(38, failed, playerStarted = true))
        assertEquals(RingOutcome.RING, ReminderLogic.ringOutcome(37, granted, playerStarted = true))
        assertEquals(RingOutcome.RING, ReminderLogic.ringOutcome(37, delayed, playerStarted = true))
        // Before Android 17 a refused focus never muted the player: unchanged behaviour.
        assertEquals(RingOutcome.RING, ReminderLogic.ringOutcome(36, failed, playerStarted = true))
        assertEquals(RingOutcome.RING, ReminderLogic.ringOutcome(26, granted, playerStarted = true))
        // No player could start: the channel sound has to do it, on every version.
        for (sdk in listOf(26, 35, 37)) for (f in listOf(failed, granted)) {
            assertEquals(RingOutcome.REPOST, ReminderLogic.ringOutcome(sdk, f, playerStarted = false))
        }
    }

    @Test fun testAlarmFollowsExactGate() {
        // The same gate decides for real doses (ReminderScheduler.fire) and the test (Notifications.showTest).
        assertTrue(ReminderLogic.ringsWithService(alarmStyle = true, canPost = true, canExact = true))
        assertFalse(ReminderLogic.ringsWithService(alarmStyle = true, canPost = true, canExact = false))
        assertFalse(ReminderLogic.ringsWithService(alarmStyle = false, canPost = true, canExact = true))
        assertFalse(ReminderLogic.ringsWithService(alarmStyle = true, canPost = false, canExact = true))
    }

    // ---- superseded slots ----

    private val h = 3_600_000L
    private val day = 1_000L * 24 * h // an arbitrary day, far from 0

    private fun dose(med: String, at: Long, status: DoseStatus = DoseStatus.PLANNED) =
        DoseEntity(id = "$med@${at / 1000}", medicationId = med, plannedAt = at, status = status, updatedAt = 0, updatedBy = "")

    @Test fun supersededOnlySlotIsCancelled() {
        // "Med A" every 15 min: 08:00 was never logged and 08:15 is due now.
        val a0 = dose("a", day + 8 * h)
        val a1 = dose("a", day + 8 * h + 15 * 60_000)
        val a2 = dose("a", day + 8 * h + 30 * 60_000)
        val all = mapOf("a" to listOf(a0, a1, a2))
        val now = day + 8 * h + 16 * 60_000
        assertTrue(ReminderLogic.isSuperseded(listOf(a0), all, now))
        assertFalse(ReminderLogic.isSuperseded(listOf(a1), all, now), "the due slot stays")
        // The later dose was taken: the earlier one is still superseded.
        val taken = mapOf("a" to listOf(a0, a1.copy(status = DoseStatus.TAKEN), a2))
        assertTrue(ReminderLogic.isSuperseded(listOf(a0), taken, now))
        // Nothing pending: not this rule's business (the empty-slot rule handles it).
        assertFalse(ReminderLogic.isSuperseded(emptyList(), all, now))
    }

    @Test fun overdueSlotIsKept() {
        // 08:00, next one at 20:00; it is 10:00: overdue, not superseded.
        val a0 = dose("a", day + 8 * h)
        val a1 = dose("a", day + 20 * h)
        val b0 = dose("b", day + 8 * h)
        val b1 = dose("b", day + 9 * h)
        val now = day + 10 * h
        val all = mapOf("a" to listOf(a0, a1), "b" to listOf(b0, b1))
        assertFalse(ReminderLogic.isSuperseded(listOf(a0), all, now))
        // A slot with one superseded dose (b) and one overdue dose (a) stays: a is still to take.
        assertTrue(ReminderLogic.isSuperseded(listOf(b0), all, now))
        assertFalse(ReminderLogic.isSuperseded(listOf(a0, b0), all, now))
        // A medicine whose doses could not be read is never treated as superseded.
        assertFalse(ReminderLogic.isSuperseded(listOf(a0, b0), mapOf("b" to listOf(b0, b1)), now))
    }
}
