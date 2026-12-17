package com.hazzatur.dosis.shared

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class MutableClock(var instant: Instant) : Clock {
    override fun now() = instant
}

/** Synthetic prescription with the same shape as a real one (no personal data in the repo). */
private val SAMPLE = """
{
  "prescription": { "title": "Sample" },
  "medications": [
    { "name": "Med A", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 10 }, "zoneId": "America/Mexico_City" },
      "alreadyTaken": ["2026-12-12T04:00:00Z"] },
    { "name": "Med B", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 480 }, "end": { "type": "days", "days": 5 }, "zoneId": "America/Mexico_City" },
      "alreadyTaken": ["2026-12-12T04:00:00Z"] }
  ],
  "instructions": [ { "kind": "ISOLATION", "text": "Stay home", "startDate": "2026-12-11", "endDate": "2026-12-18" } ],
  "appointments": [ { "title": "Follow-up", "date": "2026-12-18" } ]
}
""".trimIndent()

class RepositoryTest {
    private val mx = TimeZone.of("America/Mexico_City")
    private fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime(2026, 12, d, h, m).toInstant(mx)

    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    private val clock = MutableClock(at(12, 17, 10))
    private val repo = DosisRepository(db, "test-device", clock)

    @AfterTest fun close() = db.close()

    @Test fun importMarksFirstDosesTakenAndDoesNotRingForPast() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        val all = db.doses().everything()
        assertEquals(20 + 15, all.size)
        val taken = all.filter { it.status == DoseStatus.TAKEN }
        assertEquals(2, taken.size)
        // Past, unlogged doses must not trigger a flood of notifications.
        all.filter { it.plannedAt < clock.instant.toEpochMilliseconds() }.forEach { assertNull(it.nextAlertAt) }
        // Next alarm is tonight 22:00.
        assertEquals(at(12, 22).toEpochMilliseconds(), repo.nextAlertAt())
        assertEquals(1, db.instructions().everything().size)
        assertEquals(1, db.appointments().everything().size)
    }

    @Test fun reimportOfSameScheduleIsIdempotentPerMedication() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        assertEquals(2, db.medications().all().size)
        assertEquals(1, db.instructions().everything().size)
        repo.extendHorizons()
        repo.extendHorizons()
        assertEquals(35, db.doses().everything().size)
    }

    @Test fun classifyNeverOffersTakeNowForSupersededDose() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        val medB = db.medications().all().first { it.name == "Med B" }
        val doses = db.doses().forMedication(medB.id)
        val states = DoseLogic.classify(doses, clock.now().toEpochMilliseconds())
        // Med B 06:00 was superseded by 14:00 (both past, unlogged).
        assertEquals(DoseState.NOT_LOGGED, states[doses[1].id])
        assertEquals(DoseState.OVERDUE, states[doses[2].id])
        assertEquals(DoseState.UPCOMING, states[doses[3].id])
        assertEquals(DoseState.TAKEN, states[doses[0].id])
    }

    @Test fun alarmGroupsSlotAndRealertsThenStops() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        clock.instant = at(12, 22)
        val slots = repo.collectDueAlerts()
        assertEquals(1, slots.size)
        assertEquals(2, slots.values.first().size)
        // Re-alert 10 minutes later.
        assertEquals(at(12, 22, 10).toEpochMilliseconds(), repo.nextAlertAt())
        // Take all -> no more alerts until next slot (Med B at 06:00).
        repo.takeAllInSlot(at(12, 22).toEpochMilliseconds())
        assertEquals(at(13, 6).toEpochMilliseconds(), repo.nextAlertAt())
    }

    @Test fun realertsAreCapped() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        var t = at(12, 22)
        repeat(4) {
            clock.instant = t
            repo.collectDueAlerts()
            t = Instant.fromEpochMilliseconds(repo.nextAlertAt()!!)
        }
        // After maxAlerts, the 22:00 doses stop ringing; next alarm is the 06:00 dose.
        assertEquals(at(13, 6).toEpochMilliseconds(), repo.nextAlertAt())
    }

    @Test fun clockJumpingBackRearmsFutureDoses() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        // Clock wrongly jumps two days ahead: everything up to then is alerted or written off.
        clock.instant = at(14, 22)
        repo.collectDueAlerts()
        val skewed = db.doses().everything().first { it.plannedAt == at(13, 6).toEpochMilliseconds() }
        assertNull(skewed.nextAlertAt)
        // Clock corrected: tonight's 22:00 doses must ring again, with no change synced to other devices.
        clock.instant = at(12, 17, 10)
        assertEquals(at(12, 22).toEpochMilliseconds(), repo.nextAlertAt())
        val tonight = db.doses().everything().filter { it.plannedAt == at(12, 22).toEpochMilliseconds() }
        assertTrue(tonight.all { it.alertCount == 0 && !it.dirty })
    }

    @Test fun undoRestoresPlannedAndRearms() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        val prev = repo.takeAllInSlot(at(12, 22).toEpochMilliseconds())
        assertEquals(at(13, 6).toEpochMilliseconds(), repo.nextAlertAt())
        repo.restore(prev)
        assertEquals(at(12, 22).toEpochMilliseconds(), repo.nextAlertAt())
    }

    @Test fun stopMedicationRemovesFutureDosesOnly() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        val medA = db.medications().all().first { it.name == "Med A" }
        repo.stopMedication(medA.id)
        val remaining = db.doses().forMedication(medA.id)
        assertTrue(remaining.all { it.plannedAt <= clock.now().toEpochMilliseconds() })
        assertEquals(2, remaining.size) // 11th 22:00 (taken) + 12th 10:00 (unlogged)
    }

    @Test fun tooCloseWarning() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE))
        val medB = db.medications().all().first { it.name == "Med B" }
        val doses = db.doses().forMedication(medB.id)
        // Taking the 14:00 dose at 20:30 (1.5 h before 22:00, spacing 8 h) -> warn.
        val warn = DoseLogic.tooCloseToNextWarning(doses[2], doses, at(12, 20, 30).toEpochMilliseconds())
        assertEquals(90L, warn)
        assertNull(DoseLogic.tooCloseToNextWarning(doses[2], doses, at(12, 15).toEpochMilliseconds()))
    }
}

class SampleFileTest {
    @Test fun sampleParsesAndImports() = runTest {
        val f = java.io.File("../samples/example-prescription.json").takeIf { it.exists() }
            ?: java.io.File("samples/example-prescription.json")
        val file = PrescriptionFile.parse(f.readText())
        assertEquals(3, file.medications.size)
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        val repo = DosisRepository(db, "t", MutableClock(Instant.parse("2026-01-10T15:00:00Z")))
        repo.importPrescription(file)
        // 7 days every 8 h = 21, plus 10 syrup doses, PRN = 0.
        assertEquals(31, db.doses().everything().size)
        db.close()
    }
}
