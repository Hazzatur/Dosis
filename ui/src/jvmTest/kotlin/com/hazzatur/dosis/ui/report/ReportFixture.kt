package com.hazzatur.dosis.ui.report

import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.report.DoctorReport
import com.hazzatur.dosis.shared.report.DoctorReportModel
import com.hazzatur.dosis.shared.report.ReportInput
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * Synthetic report data (no personal data: "Testamol", "Placebina"…), Mexico City, December 2026. Used by the
 * golden tests (same model through the v0.4 and the v0.5 writers) and by the screen test (seeded into Room).
 */
object ReportFixture {
    val zone: TimeZone = TimeZone.of("America/Mexico_City")
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN

    fun ms(d: Int, h: Int, m: Int = 0): Long = LocalDateTime(2026, 12, d, h, m).toInstant(zone).toEpochMilliseconds()

    private fun spec(rule: ScheduleRule) = DosisRepository.scheduleJson.encodeToString(
        ScheduleSpec.serializer(), ScheduleSpec(rule, EndCondition.Never, zone.id),
    )

    private fun med(
        id: String, name: String, strength: String, rule: ScheduleRule, amount: Double = 1.0, unit: String = "tablet",
        instructions: String = "", stoppedAt: Long? = null, deleted: Boolean = false,
    ) = MedicationEntity(
        id = id, name = name, strength = strength, doseAmount = amount, doseUnit = unit, instructions = instructions,
        scheduleJson = spec(rule), stoppedAt = stoppedAt, createdAt = 0, updatedAt = 1, updatedBy = "t", deleted = deleted,
    )

    private fun dose(
        med: String, planned: Long, status: DoseStatus = DoseStatus.PLANNED, actual: Long? = null, note: String = "",
        amount: Double? = null, unit: String = "tablet",
    ) = DoseEntity(
        id = DoseEntity.idFor(med, planned), medicationId = med, plannedAt = planned, status = status,
        actualAt = actual ?: if (status == DoseStatus.TAKEN) planned else null, note = note, updatedAt = 1, updatedBy = "t",
        amount = amount ?: if (status != DoseStatus.PLANNED) 1.0 else null,
        amountUnit = if (status != DoseStatus.PLANNED) unit else null,
    )

    private var seq = 0
    private fun prn(med: String, at: Long, amount: Double = 20.0, unit: String = "drop", note: String = "") = DoseEntity(
        id = DoseLogic.asNeededId(med, "p${seq++}"), medicationId = med, plannedAt = at, status = DoseStatus.TAKEN,
        actualAt = at, note = note, updatedAt = 1, updatedBy = "t", amount = amount, amountUnit = unit,
    )

    private fun temp(at: Long, c: Double, enteredF: Double? = null, after: Boolean = false) = VitalEntity(
        id = "t$at", takenAt = at, temperatureC = c, temperatureEntered = enteredF ?: c,
        temperatureUnit = if (enteredF != null) "F" else "C", afterAntipyretic = after, updatedAt = 1, updatedBy = "t",
    )

    private fun bp(at: Long, s: Int?, d: Int?, pulse: Int? = null, spo2: Int? = null) =
        VitalEntity(id = "b$at", takenAt = at, systolic = s, diastolic = d, pulse = pulse, spo2 = spo2, updatedAt = 1, updatedBy = "t")

    private fun instruction(id: String, kind: InstructionKind, text: String, start: String? = null, end: String? = null, done: Boolean = false, answer: String = "") =
        InstructionEntity(id = id, kind = kind, text = text, startDate = start, endDate = end, done = done, answer = answer, updatedAt = 1, updatedBy = "t")

    /** Every section of the report: interval/times/as-needed/removed medicines, exceptions with notes, fever, BP. */
    fun full(): ReportInput {
        val doses = mutableListOf<DoseEntity>()
        // Testamol 500 mg every 8 h from Dec 8 08:00; ½ tablet from Dec 11.
        val testamol = med("A", "Testamol", "500 mg", ScheduleRule.Interval(LocalDateTime(2026, 12, 8, 8, 0).toInstant(zone), 480), amount = 0.5, instructions = "with food")
        for (i in 0 until 20) {
            val p = ms(8, 8) + i * 8 * HOUR
            val amount = if (p >= ms(11, 0)) 0.5 else 1.0
            doses += when (i) {
                2 -> dose("A", p, DoseStatus.TAKEN, actual = p + 2 * HOUR + 10 * MIN, amount = amount, note = "fell asleep")
                5 -> dose("A", p, DoseStatus.SKIPPED, actual = p + 5 * MIN, amount = amount, note = "nausea")
                7 -> dose("A", p, DoseStatus.UNKNOWN, actual = p, amount = amount)
                9 -> dose("A", p)
                12 -> dose("A", p, DoseStatus.TAKEN, actual = p + 26 * HOUR, amount = amount)
                in 0..17 -> dose("A", p, DoseStatus.TAKEN, actual = p + 10 * MIN, amount = amount)
                else -> dose("A", p)
            }
        }
        // Placebina 10 mg at 08:00 and 20:30 from Dec 10, stopped on Dec 13.
        val placebina = med(
            "B", "Placebina", "10 mg", ScheduleRule.TimesOfDay(LocalDate(2026, 12, 10), listOf(LocalTime(8, 0), LocalTime(20, 30))),
            stoppedAt = ms(13, 9),
        )
        for (d in 10..13) for ((h, m) in listOf(8 to 0, 20 to 30)) {
            val p = ms(d, h, m)
            if (p > ms(13, 9)) continue
            doses += if (d == 11 && h == 20) dose("B", p) else dose("B", p, DoseStatus.TAKEN, actual = p + 3 * MIN)
        }
        // Placebina gotas as needed: at least 6 h apart, max 2 in 24 h.
        val gotas = med("C", "Placebina gotas", "", ScheduleRule.AsNeeded(360, 2), amount = 20.0, unit = "drop")
        doses += prn("C", ms(9, 10))
        doses += prn("C", ms(9, 13), note = "headache")
        doses += prn("C", ms(9, 22), amount = 15.0)
        doses += prn("C", ms(12, 7, 30))
        // Ficticina every 90 min, removed from the app (one dose in range).
        val ficticina = med("D", "Ficticina", "2 mL", ScheduleRule.Interval(LocalDateTime(2026, 12, 5, 6, 0).toInstant(zone), 90), unit = "mL", deleted = true)
        doses += dose("D", ms(5, 6), DoseStatus.TAKEN, unit = "mL")
        doses += dose("D", ms(5, 7, 30), DoseStatus.TAKEN, actual = ms(5, 7, 45), unit = "mL")
        // Prn with no use in range.
        val unused = med("E", "Ejemplina", "5 mg", ScheduleRule.AsNeeded(null, 3))

        val vitals = listOf(
            temp(ms(9, 7), 36.8),
            temp(ms(9, 21), 38.4),
            temp(ms(9, 23, 30), 37.4, after = true),
            temp(ms(10, 6), 38.9, enteredF = 102.0),
            temp(ms(10, 8, 15), 38.1, after = true),
            temp(ms(10, 20), 37.2),
            temp(ms(12, 9), 36.65),
            temp(ms(13, 19), 38.05),
            bp(ms(9, 8), 145, 92, pulse = 88, spo2 = 97),
            bp(ms(10, 8), 118, 76, pulse = 72),
            bp(ms(11, 8), 85, 55, pulse = 60, spo2 = 93),
            bp(ms(12, 8), null, null, pulse = 70, spo2 = 98),
            bp(ms(13, 8), 128, null),
        )
        val instructions = listOf(
            instruction("i1", InstructionKind.DIET, "Soft diet, plenty of fluids", start = "2026-12-08", end = "2026-12-20"),
            instruction("i2", InstructionKind.GENERAL, "Rest at home"),
            instruction("q1", InstructionKind.QUESTION, "Can I take Testamol with milk?"),
            instruction("q2", InstructionKind.QUESTION, "¿Cuándo vuelvo a trabajar?"),
            instruction("q3", InstructionKind.QUESTION, "Is the rash normal?", done = true, answer = "Yes, it fades in a week"),
            instruction("q4", InstructionKind.QUESTION, "Shower allowed?", done = true),
        )
        val appointments = listOf(
            AppointmentEntity(id = "a1", title = "Check-up", date = "2026-12-05", time = "10:30:00", location = "Clinic 3", updatedAt = 1, updatedBy = "t"),
            AppointmentEntity(id = "a2", title = "Lab tests", date = "2026-12-18", updatedAt = 1, updatedBy = "t"),
        )
        return ReportInput(listOf(testamol, placebina, gotas, ficticina, unused), doses, vitals, instructions, appointments)
    }

    /** Over the limits: hourly doses never logged (exceptions cut at 60), 24 BP readings (truncated), many questions. */
    fun many(questions: Int): ReportInput {
        val hourly = med("H", "Testamol", "", ScheduleRule.Interval(LocalDateTime(2026, 12, 10, 0, 0).toInstant(zone), 60))
        val doses = (0 until 80).map { dose("H", ms(10, 0) + it * HOUR) }
        val vitals = (0 until 24).map { i -> bp(ms(10, 0) + i * 3 * HOUR, 100 + i * 3, 60 + i, pulse = 60 + i, spo2 = 90 + i % 9) }
        val qs = (1..questions).map { i ->
            instruction("q$i", InstructionKind.QUESTION, "Question number $i about the treatment, the dose, the diet and the next visit, written out in full")
        }
        return ReportInput(listOf(hourly), doses, vitals, qs)
    }

    /** Report range Dec 1..14, "now" Dec 14 09:00 Mexico City (= FakeServices' clock). */
    val now: Long = ms(14, 9)
    val from = LocalDate(2026, 12, 1)
    val to = LocalDate(2026, 12, 14)

    fun model(input: ReportInput, notes: Boolean, from: LocalDate = this.from, to: LocalDate = this.to): DoctorReportModel =
        DoctorReport.build(input, from, to, zone, now, notes)

    class Case(val name: String, val input: ReportInput, val model: DoctorReportModel, val patient: String?)

    /** The cases every golden file covers ("many-11" ends with 1 more question, "many-30" with 20). */
    fun cases(): List<Case> = listOf(
        Case("full-notes", full(), model(full(), notes = true), "Test Patient"),
        Case("full", full(), model(full(), notes = false), "  Test Patient  "),
        Case("many-11", many(11), model(many(11), notes = false), null),
        Case("many-30", many(30), model(many(30), notes = false), ""),
        Case("other-dates", full(), model(full(), notes = false, from = LocalDate(2026, 11, 1), to = LocalDate(2026, 11, 3)), null),
        Case("nothing", ReportInput(emptyList(), emptyList()), model(ReportInput(emptyList(), emptyList()), notes = true), null),
    )

    /** Writes [input] into [db] (the screen test reads it back through Backup.from). */
    suspend fun seed(db: AppDatabase, input: ReportInput) {
        db.medications().upsert(*input.medications.toTypedArray())
        db.doses().upsertAll(input.doses)
        db.vitals().upsert(*input.vitals.toTypedArray())
        input.instructions.forEach { db.instructions().upsert(it) }
        input.appointments.forEach { db.appointments().upsert(it) }
    }
}
