package com.hazzatur.dosis.ui.calendar

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.testing.FakeServices
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * Synthetic calendar data around FakeServices' fixed "now" (Mon 2026-12-14 09:00 in America/Mexico_City):
 *  - Dec 10: one as-needed Placebina only (no schedule)            → kind NONE, prn 1
 *  - Dec 11: Testamol 08:00 + 20:00 never logged                   → NONE_TAKEN
 *  - Dec 12: both taken                                            → ALL_TAKEN
 *  - Dec 13: 08:00 taken, 20:00 skipped, + as-needed Placebina      → PARTIAL 1/2, prn 1
 *  - Dec 14: 08:00 taken, 20:00 upcoming                           → ALL_TAKEN (1 due, 1 taken)
 *  - Dec 15: both upcoming                                         → PLANNED
 */
object CalendarFixture {
    val zone: TimeZone = TimeZone.of("America/Mexico_City")
    const val TESTAMOL = "med-testamol"
    const val PLACEBINA = "med-placebina"

    fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long = LocalDateTime(y, m, d, h, min).toInstant(zone).toEpochMilliseconds()

    val meds = listOf(
        MedicationEntity(id = TESTAMOL, name = "Testamol", doseAmount = 1.0, doseUnit = "tablet", colorArgb = 0xFF00897B, scheduleJson = "{}", createdAt = 0, updatedAt = 0, updatedBy = "t"),
        MedicationEntity(id = PLACEBINA, name = "Placebina", doseAmount = 5.0, doseUnit = "mL", scheduleJson = "{}", createdAt = 0, updatedAt = 0, updatedBy = "t"),
    )

    private fun dose(day: Int, hour: Int, status: DoseStatus = DoseStatus.PLANNED): DoseEntity {
        val p = at(2026, 12, day, hour)
        return DoseEntity(
            id = DoseEntity.idFor(TESTAMOL, p), medicationId = TESTAMOL, plannedAt = p, status = status,
            actualAt = if (status == DoseStatus.PLANNED) null else p + 5 * 60_000, updatedAt = 0, updatedBy = "t",
        )
    }

    private fun prn(day: Int, hour: Int, tag: String): DoseEntity {
        val p = at(2026, 12, day, hour)
        return DoseEntity(
            id = DoseLogic.asNeededId(PLACEBINA, tag), medicationId = PLACEBINA, plannedAt = p, status = DoseStatus.TAKEN,
            actualAt = p, updatedAt = 0, updatedBy = "t",
        )
    }

    val doses = listOf(
        prn(10, 12, "a"),
        dose(11, 8), dose(11, 20),
        dose(12, 8, DoseStatus.TAKEN), dose(12, 20, DoseStatus.TAKEN),
        dose(13, 8, DoseStatus.TAKEN), dose(13, 20, DoseStatus.SKIPPED), prn(13, 12, "b"),
        dose(14, 8, DoseStatus.TAKEN), dose(14, 20),
        dose(15, 8), dose(15, 20),
    )

    fun date(d: Int) = LocalDate(2026, 12, d)

    fun fill(s: FakeServices) = runBlocking {
        s.db.medications().upsert(*meds.toTypedArray())
        s.db.doses().upsertAll(doses)
    }
}
