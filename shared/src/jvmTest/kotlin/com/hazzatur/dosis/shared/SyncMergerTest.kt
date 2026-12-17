package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** applyRemote on an in-memory Room database. */
class SyncMergerTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 17, 10))
    private val repo = DosisRepository(db, "local", clock)

    @AfterTest fun close() = db.close()

    private suspend fun setup() = repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))

    @Test fun remoteTakenStopsTheAlert() = runTest {
        setup()
        val d = db.doses().byId(DoseEntity.idFor(repo.med("Med A").id, ms(12, 22)))!!
        assertEquals(ms(12, 22), d.nextAlertAt)
        val remote = d.copy(status = DoseStatus.TAKEN, actualAt = ms(12, 17), updatedAt = ms(12, 17), updatedBy = "remote")
        val report = repo.applyRemote(listOf(SyncCodec.encode(remote)))
        assertEquals(1, report.applied)
        val after = db.doses().byId(d.id)!!
        assertEquals(DoseStatus.TAKEN, after.status)
        assertNull(after.nextAlertAt)
        assertTrue(!after.dirty)
        assertEquals(ms(12, 22), repo.nextAlertAt()) // Med B still rings at 22:00
    }

    @Test fun remoteScheduleChangeRegeneratesLocally() = runTest {
        setup()
        val med = repo.med("Med B")
        val spec = repo.specOf(med)
        val newSpec = spec.copy(rule = ScheduleRule.Interval(at(12, 23), 720), effectiveFrom = at(12, 23))
        val remote = med.copy(scheduleJson = DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), newSpec),
            updatedAt = ms(12, 17, 10) + 5_000, updatedBy = "remote")
        repo.applyRemote(listOf(SyncCodec.encode(remote)))
        val future = repo.liveDoses("Med B").filter { it.plannedAt > clock.instant.toEpochMilliseconds() }
        assertEquals(ms(12, 23), future.first().plannedAt)
        assertTrue(future.zipWithNext().all { (x, y) -> y.plannedAt - x.plannedAt == 12 * 3_600_000L })
        // Past history (taken first dose, unlogged 06:00 / 14:00) is untouched.
        assertEquals(3, repo.liveDoses("Med B").count { it.plannedAt < ms(12, 17) })
        assertTrue(db.doses().everything().filter { it.updatedAt == 0L }.none { it.dirty })
    }

    @Test fun remoteStopAndDeleteAreSticky() = runTest {
        setup()
        val med = repo.med("Med A")
        repo.applyRemote(listOf(SyncCodec.encode(med.copy(stoppedAt = ms(12, 17), updatedAt = ms(12, 17), updatedBy = "remote"))))
        assertTrue(repo.liveDoses("Med A").none { it.status == DoseStatus.PLANNED && it.plannedAt > ms(12, 17) })
        // An older un-stopped copy doesn't revive it, nor does a newer edit.
        repo.applyRemote(listOf(SyncCodec.encode(med.copy(updatedAt = ms(12, 16), updatedBy = "old"))))
        repo.applyRemote(listOf(SyncCodec.encode(med.copy(instructions = "x", updatedAt = ms(12, 18), updatedBy = "other"))))
        assertEquals(ms(12, 17), repo.med("Med A").stoppedAt)
        // A newer edit that lost a field to stickiness is re-stamped and queued, so the server converges.
        assertTrue(repo.med("Med A").dirty && repo.med("Med A").updatedBy == "local")

        val tomb = SyncRecord("medication", med.id, ms(12, 19), "remote", deleted = true, data = "{}")
        repo.applyRemote(listOf(tomb))
        assertTrue(repo.med("Med A").deleted)
        repo.applyRemote(listOf(SyncCodec.encode(med.copy(updatedAt = ms(12, 20), updatedBy = "remote"))))
        assertTrue(repo.med("Med A").deleted)
        assertTrue(db.doses().forMedication(med.id).all { it.status == DoseStatus.TAKEN })
    }

    @Test fun remoteResumeRegeneratesFromItsNextDose() = runTest {
        setup()
        val id = repo.med("Med A").id
        repo.stopMedication(id)
        val stopped = repo.med("Med A")
        clock.instant = at(13, 8)
        val spec = repo.specOf(stopped)
        val resumedSpec = com.hazzatur.dosis.shared.schedule.DoseExpander.reanchor(spec, spec, emptyList(), at(13, 10), ms(13, 8))
        val remote = stopped.copy(stoppedAt = null, scheduleJson = DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), resumedSpec),
            updatedAt = ms(13, 8), updatedBy = "remote")
        repo.applyRemote(listOf(SyncCodec.encode(remote)))
        assertNull(repo.med("Med A").stoppedAt)
        val live = repo.liveDoses("Med A")
        assertTrue(live.none { it.plannedAt in (ms(12, 17, 10) + 1) until ms(13, 10) })
        assertEquals(ms(13, 10), live.first { it.plannedAt > ms(13, 8) }.nextAlertAt)
    }

    @Test fun unreadableOrUnknownRecordsAreSkipped() = runTest {
        setup()
        val report = repo.applyRemote(listOf(
            SyncRecord("nope", "x", 1, "r", data = "{}"),
            SyncRecord("dose", "y", 1, "r", data = "not json"),
            SyncRecord("vital", "v-1", 5, "r", data = "{\"id\":\"v-1\",\"takenAt\":5,\"temperatureC\":38.4}"),
        ))
        assertEquals(2, report.skipped)
        assertEquals(1, report.applied)
        assertEquals(38.4, db.vitals().byId("v-1")!!.temperatureC)
    }
}
