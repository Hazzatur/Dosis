package com.hazzatur.dosis.ui.meds

import androidx.compose.material3.SnackbarHostState
import com.hazzatur.dosis.shared.repo.PrnBlock
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.today.TodayFixture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The as-needed flow: guard check, "wait" vs "log it anyway" (with the override note), "took it earlier". */
class PrnSheetTest {
    private val f = TodayFixture()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val flow = PrnFlow(f.services, scope, SnackbarHostState())

    @AfterTest fun close() {
        // Wait for the coroutines before the database closes (a query still running would crash the JVM).
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        f.services.db.close()
    }

    private suspend fun taken() = f.services.db.doses().takenForMedication(f.gotas.id)

    private suspend fun until(what: String, check: suspend () -> Boolean) = withTimeout(10_000) {
        while (!check()) delay(10)
    }.also { assertTrue(check(), what) }

    @Test fun allowed_dose_is_logged_without_a_dialog() = runBlocking {
        f.seed()
        flow.takeNow(f.gotas)
        until("logged") { taken().size == 1 }
        val d = taken().single()
        assertEquals(f.now, d.actualAt)
        assertEquals("", d.note)
        assertNull(flow.pending)
    }

    @Test fun too_soon_asks_first_and_wait_logs_nothing() = runBlocking {
        f.seed()
        f.services.repo.takeAsNeeded(f.gotas.id, f.at(8, 0))
        flow.takeNow(f.gotas)
        until("guard dialog") { flow.pending != null }
        val p = flow.pending!!
        assertEquals(PrnBlock.MIN_INTERVAL, p.check.block)
        assertEquals(f.at(12, 0), p.check.nextAllowedAt)
        assertEquals(f.at(8, 0), p.check.lastTakenAt)
        assertEquals(1, taken().size)

        // "Wait" just closes the dialog.
        flow.pending = null
        delay(100)
        assertEquals(1, taken().size)

        // "Log it anyway" records it, with the override note.
        flow.takeNow(f.gotas)
        until("guard dialog again") { flow.pending != null }
        flow.pending = null
        flow.log(p.med, p.atMs, "Logged despite the minimum-interval warning")
        until("logged anyway") { taken().size == 2 }
        assertEquals("Logged despite the minimum-interval warning", taken().last().note)
    }

    @Test fun daily_maximum_is_reported() = runBlocking {
        f.seed()
        for (t in listOf(f.at(13, 0, day = 13), f.at(20, 0, day = 13), f.at(3, 0))) f.services.repo.takeAsNeeded(f.gotas.id, t)
        flow.takeNow(f.gotas)
        until("guard dialog") { flow.pending != null }
        val c = flow.pending!!.check
        assertEquals(PrnBlock.MAX_PER_DAY, c.block)
        assertEquals(3, c.takenLast24h)
        assertEquals(3, c.maxPerDay)
        assertEquals(f.at(13, 0), c.nextAllowedAt)
        assertEquals(3, c.recentAll.size)
    }

    @Test fun took_it_earlier_means_today_or_last_night() {
        val now = f.at(9, 0)
        assertEquals(f.at(7, 15), prnEarlierAt(7, 15, now, f.zone))
        assertEquals(f.at(9, 0), prnEarlierAt(9, 0, now, f.zone))
        assertEquals(f.at(23, 0, day = 13), prnEarlierAt(23, 0, now, f.zone))
    }

    @Test fun when_text_today_yesterday_and_older() {
        val dt = JvmDateTimeText(locale = { Locale.US }, zone = { ZoneId.of(f.zone.id) })
        val now = f.at(9, 0)
        assertEquals(dt.time(f.at(7, 5)), whenText(f.at(7, 5), now, f.zone, dt, "yesterday"))
        assertEquals("yesterday " + dt.time(f.at(21, 0, day = 13)), whenText(f.at(21, 0, day = 13), now, f.zone, dt, "yesterday"))
        val older = whenText(f.at(21, 0, day = 11), now, f.zone, dt, "yesterday")
        assertTrue(older.startsWith("Dec 11, 2026 "), older)
        assertNotNull(older)
    }
}
