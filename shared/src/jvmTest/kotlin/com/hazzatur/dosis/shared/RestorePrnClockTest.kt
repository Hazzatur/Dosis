package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.PrnBlock
import com.hazzatur.dosis.shared.sync.HybridClock
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestoreTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 17, 10))
    private val repo = DosisRepository(db, "phone", clock)

    @AfterTest fun close() = db.close()

    @Test fun backupIncludesDeletedMedicationsAndRejectsForeignFiles() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        repo.deleteMedication(repo.med("Med A").id)
        val b = Backup.from(db, clock.instant.toEpochMilliseconds())
        assertEquals(2, b.medications.size)
        assertTrue(b.medications.any { it.deleted })
        val text = Backup.encode(b)
        assertEquals(b, Backup.decode(text))
        assertFailsWith<IllegalArgumentException> { Backup.decode(text.replace("dosis.backup", "other")) }
        assertFailsWith<IllegalArgumentException> { Backup.decode(text.replace("\"version\": 2", "\"version\": 3")) }
    }

    @Test fun restoringAnOldBackupOverNewerDataOnlyAdds() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val medA = repo.med("Med A").id
        val medB = repo.med("Med B").id
        clock.instant = at(12, 17, 20)
        repo.take(DoseEntity.idFor(medB, ms(12, 14)), ms(12, 14))          // will be in the backup
        val old = Backup.encode(Backup.from(db, clock.instant.toEpochMilliseconds()))

        // After the backup: Med A stopped, Med B deleted, a dose logged differently, a vital deleted.
        clock.instant = at(12, 18)
        repo.stopMedication(medA)
        repo.skip(DoseEntity.idFor(medB, ms(12, 14)))
        repo.deleteMedication(medB)

        // Fresh phone: imports the same prescription, then restores the backup.
        val db2 = memoryDb()
        try {
            val other = DosisRepository(db2, "phone-2", MutableClock(at(12, 19)))
            other.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
            val r = other.restoreBackup(Backup.decode(old))
            assertTrue(r.applied > 0)
            assertEquals(DoseStatus.TAKEN, db2.doses().byId(DoseEntity.idFor(medB, ms(12, 14)))!!.status)
        } finally { db2.close() }

        // Same phone: the old backup can't undo the stop, the delete, or the newer SKIPPED.
        val report = repo.restoreBackup(Backup.decode(old))
        assertEquals(ms(12, 18), repo.med("Med A").stoppedAt)
        assertTrue(repo.med("Med B").deleted)
        assertEquals(DoseStatus.SKIPPED, db.doses().byId(DoseEntity.idFor(medB, ms(12, 14)))!!.status)
        assertTrue(repo.liveDoses("Med A").none { it.status == DoseStatus.PLANNED && it.plannedAt > ms(12, 18) })
        assertTrue(report.skipped > 0) // the backup's PLANNED rows
    }
}

class PrnTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 17))
    private val repo = DosisRepository(db, "phone", clock)

    @AfterTest fun close() = db.close()

    @Test fun guardChecksSpacingDailyMaximumAndListsEverythingRecent() = runTest {
        repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
        val e = repo.med("Med E").id // every ≥ 6 h, max 3 per day
        assertTrue(repo.asNeededCheck(e, ms(12, 8)).allowed)
        val first = repo.takeAsNeeded(e, ms(12, 8))!!
        assertTrue(first.id.contains("@prn-") && first.id.startsWith("$e@"))
        assertEquals(DoseStatus.TAKEN, first.status)
        assertNull(first.nextAlertAt)

        val early = repo.asNeededCheck(e, ms(12, 12))
        assertFalse(early.allowed)
        assertEquals(PrnBlock.MIN_INTERVAL, early.block)
        assertEquals(ms(12, 14), early.nextAllowedAt)
        assertEquals(360, early.minIntervalMinutes)

        repo.takeAsNeeded(e, ms(12, 14))
        repo.takeAsNeeded(e, ms(12, 20))
        val full = repo.asNeededCheck(e, ms(13, 3))
        assertEquals(PrnBlock.MAX_PER_DAY, full.block)
        assertEquals(3, full.takenLast24h)
        assertEquals(3, full.maxPerDay)
        assertEquals(ms(13, 8), full.nextAllowedAt) // when the 08:00 dose leaves the window

        // recentAll covers scheduled doses of other medicines too, newest first, with name and strength.
        repo.take(DoseEntity.idFor(repo.med("Med A").id, ms(12, 10)), ms(12, 10))
        val recent = repo.asNeededCheck(e, ms(12, 21)).recentAll
        assertEquals(listOf("Med E", "Med E", "Med A", "Med E", "Med A"), recent.map { it.medicationName })
        assertTrue(recent.zipWithNext().all { (x, y) -> x.takenAt >= y.takenAt })
    }

    @Test fun sameMillisecondEntriesAreBothKeptAndUndoTombstones() = runTest {
        repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
        val e = repo.med("Med E").id
        val one = repo.takeAsNeeded(e, ms(12, 9))!!
        val two = repo.takeAsNeeded(e, ms(12, 9))!!
        assertEquals(2, db.doses().forMedication(e).size)
        assertEquals(one.plannedAt + 1, two.plannedAt)
        assertEquals(ms(12, 9), two.actualAt)
        repo.undoAsNeeded(two.id)
        val gone = db.doses().byId(two.id)!!
        assertTrue(gone.deleted && gone.dirty)
        assertEquals(1, db.doses().forMedication(e).size)
        assertNull(repo.takeAsNeeded("missing", ms(12, 9)))
    }

    @Test fun asNeededRowsNeverMakeScheduledDosesNotLogged() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val medB = repo.med("Med B").id
        clock.instant = at(12, 15)
        repo.takeAsNeeded(medB, ms(12, 14, 30)) // an extra, unscheduled dose
        val doses = db.doses().forMedication(medB)
        val states = DoseLogic.classify(doses, ms(12, 15))
        assertEquals(DoseState.DUE, states[DoseEntity.idFor(medB, ms(12, 14))])
        assertEquals(DoseState.TAKEN, states[doses.first(DoseLogic::isAsNeeded).id])
        val csv = CsvExport.doses(doses, mapOf(medB to repo.med("Med B")), { it.toString() }, nowMs = ms(12, 15))
        assertEquals(1 + 4, csv.trim().lines().size) // header + 22:00, 06:00, 14:00, PRN 14:30 (future rows left out)
    }
}

class HybridClockTest {
    @Test fun stampsAreMonotonicAndSeeded() = runTest {
        var wall = 1_000L
        val c = HybridClock({ wall }, { 5_000L })
        assertEquals(5_001, c.stamp())
        assertEquals(5_002, c.stamp())
        wall = 10_000
        assertEquals(10_000, c.stamp())
        assertEquals(10_001, c.stamp()) // same wall ms
    }

    @Test fun observeIsClampedToADayAhead() = runTest {
        val wall = 1_000_000L
        val c = HybridClock({ wall })
        c.observe(wall + 500)
        assertEquals(wall + 501, c.stamp())
        c.observe(wall + 365L * 86_400_000)
        assertEquals(wall + HybridClock.MAX_SKEW_MS + 1, c.stamp())
        c.clampTo(wall)
        assertEquals(wall + 1, c.stamp())
    }

    @Test fun repositoryStampsFollowTheNewestStampInTheDatabase() = runTest {
        val db = memoryDb()
        try {
            val clock = MutableClock(at(12, 17))
            DosisRepository(db, "a", MutableClock(at(14, 17))).importPrescription(PrescriptionFile.parse(SAMPLE_RX)) // clock ahead
            val repo = DosisRepository(db, "a", clock)
            val id = DoseEntity.idFor(repo.med("Med A").id, ms(12, 10))
            repo.take(id, ms(12, 10))
            val d = db.doses().byId(id)!!
            assertTrue(d.updatedAt > ms(14, 17), "stamp must exceed the newest stored stamp")
            assertEquals(ms(12, 10), d.actualAt) // business time stays wall-clock
        } finally { db.close() }
    }
}

class CsvTest {
    @Test fun formulaInjectionIsNeutralised() {
        assertEquals("'=1+1", CsvExport.safeCell("=1+1"))
        assertEquals("'+x", CsvExport.safeCell("+x"))
        assertEquals("'-x", CsvExport.safeCell("-x"))
        assertEquals("'@x", CsvExport.safeCell("@x"))
        assertEquals("'\tx", CsvExport.safeCell("\tx"))
        assertEquals("ok =1", CsvExport.safeCell("ok =1"))
        val v = com.hazzatur.dosis.shared.db.VitalEntity("v", takenAt = 5, note = "=HYPERLINK(\"x\")", updatedAt = 1, updatedBy = "a")
        val csv = CsvExport.vitals(listOf(v, v.copy(id = "w", takenAt = 50)), { it.toString() }, nowMs = 10)
        assertEquals(2, csv.trim().lines().size)
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"x\"\")\""))
    }
}

class IsolationTest {
    @Test fun oneBrokenScheduleDoesNotStopTheOthers() = runTest {
        val db = memoryDb()
        try {
            val clock = MutableClock(at(12, 17))
            val repo = DosisRepository(db, "a", clock)
            val logs = ArrayList<String>()
            val old = DosisRepository.log
            DosisRepository.log = { logs += it }
            try {
                repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
                val d = repo.med("Med D")
                // A schedule written by a newer app version this one can't read.
                db.medications().upsert(d.copy(scheduleJson = "{\"rule\":{\"type\":\"lunar\"},\"end\":{\"type\":\"never\"},\"zoneId\":\"UTC\"}"))
                clock.instant = at(20, 17)
                repo.extendHorizons()
                assertEquals(1, logs.size)
                assertTrue(logs.single().contains(d.id) && !logs.single().contains("Med D"))
                assertNotNull(repo.nextAlertAt())
                assertTrue(repo.liveDoses("Med A").any { it.plannedAt > ms(20, 17) })
            } finally { DosisRepository.log = old }
        } finally { db.close() }
    }
}
