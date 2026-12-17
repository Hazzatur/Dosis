package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.report.CourseStatus
import com.hazzatur.dosis.shared.report.DoctorReport
import com.hazzatur.dosis.shared.report.ExceptionKind
import com.hazzatur.dosis.shared.report.Mark
import com.hazzatur.dosis.shared.report.PagePlan
import com.hazzatur.dosis.shared.report.ReportInput
import com.hazzatur.dosis.shared.report.ScheduleSummary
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Synthetic data only ("Med A", "Pain PRN"…). Times are Mexico City local, December 2026 (see Fixtures). */
class DoctorReportTest {
    private val min = 60_000L
    private val hour = 60 * min

    private fun spec(rule: ScheduleRule) = DosisRepository.scheduleJson.encodeToString(
        ScheduleSpec.serializer(), ScheduleSpec(rule, EndCondition.Never, "America/Mexico_City"),
    )

    private fun med(id: String, rule: ScheduleRule = ScheduleRule.Interval(at(1, 8), 480), amount: Double = 1.0, deleted: Boolean = false) =
        MedicationEntity(
            id = id, name = "Med $id", strength = "500 mg", doseAmount = amount, doseUnit = "tablet",
            scheduleJson = spec(rule), createdAt = 0, updatedAt = 1, updatedBy = "t", deleted = deleted,
        )

    private val prnRule = ScheduleRule.AsNeeded(minIntervalMinutes = 360, maxPerDay = 4)

    private fun dose(
        med: String, planned: Long, status: DoseStatus = DoseStatus.PLANNED, actual: Long? = null,
        note: String = "", amount: Double? = null, unit: String? = null, deleted: Boolean = false,
    ) = DoseEntity(
        id = DoseEntity.idFor(med, planned), medicationId = med, plannedAt = planned, status = status,
        actualAt = actual ?: if (status == DoseStatus.TAKEN) planned else null, note = note,
        updatedAt = 1, updatedBy = "t", amount = amount ?: if (status != DoseStatus.PLANNED) 1.0 else null,
        amountUnit = unit ?: if (status != DoseStatus.PLANNED) "tablet" else null, deleted = deleted,
    )

    private var prnSeq = 0
    private fun prn(med: String, at: Long, note: String = "") = DoseEntity(
        id = DoseLogic.asNeededId(med, "u${prnSeq++}"), medicationId = med, plannedAt = at, status = DoseStatus.TAKEN,
        actualAt = at, note = note, updatedAt = 1, updatedBy = "t", amount = 1.0, amountUnit = "tablet",
    )

    private fun temp(at: Long, c: Double?, enteredF: Double? = null, after: Boolean = false) = VitalEntity(
        id = "v$at", takenAt = at, temperatureC = c, temperatureEntered = enteredF ?: c,
        temperatureUnit = if (enteredF != null) "F" else "C", afterAntipyretic = after, updatedAt = 1, updatedBy = "t",
    )

    private fun bp(at: Long, s: Int?, d: Int?, spo2: Int? = null) =
        VitalEntity(id = "b$at", takenAt = at, systolic = s, diastolic = d, spo2 = spo2, updatedAt = 1, updatedBy = "t")

    private fun day(d: Int) = LocalDate(2026, 12, d)

    private fun build(input: ReportInput, from: Int, to: Int, now: Long = ms(20, 12), notes: Boolean = false) =
        DoctorReport.build(input, day(from), day(to), MX, now, notes)

    // ---------------- adherence ----------------

    @Test
    fun countsPerStatusWithLateThreshold() {
        val doses = mutableListOf<DoseEntity>()
        // 15 due doses on days 10..14 at 08:00, 16:00, 00:00(+1).
        val planned = (0 until 15).map { ms(10, 8) + it * 8 * hour }
        planned.forEachIndexed { i, p ->
            doses += when (i) {
                0 -> dose("A", p, DoseStatus.TAKEN, actual = p + 60 * min) // exactly 60 min: still on time
                1 -> dose("A", p, DoseStatus.TAKEN, actual = p - 20 * min) // early: on time
                5 -> dose("A", p, DoseStatus.TAKEN, actual = p + 2 * hour + 10 * min) // late
                7 -> dose("A", p, DoseStatus.SKIPPED, actual = p)
                9 -> dose("A", p) // never logged
                else -> dose("A", p, DoseStatus.TAKEN)
            }
        }
        val now = planned.last() + 30 * min
        doses += dose("A", planned.last() + 8 * hour) // future: excluded
        doses += dose("A", ms(9, 8), DoseStatus.SKIPPED) // before the range
        doses += dose("A", planned[3] + 1000, DoseStatus.SKIPPED, deleted = true) // tombstone

        val r = build(ReportInput(listOf(med("A")), doses), 10, 20, now)
        val c = assertNotNull(r.medications.single().counts)
        assertEquals(15, c.due)
        assertEquals(12, c.onTime)
        assertEquals(1, c.late)
        assertEquals(1, c.skipped)
        assertEquals(0, c.unknown)
        assertEquals(1, c.notLogged)
        assertEquals(c.due, c.onTime + c.late + c.skipped + c.unknown + c.notLogged)

        assertEquals(listOf(ExceptionKind.LATE, ExceptionKind.SKIPPED, ExceptionKind.NOT_LOGGED), r.exceptions.map { it.kind })
        val late = r.exceptions.first()
        assertEquals(planned[5], late.plannedAt)
        assertEquals(2 * hour + 10 * min, late.delayMs)
        assertEquals(planned[5] + 2 * hour + 10 * min, late.actualAt)
        assertEquals(0, r.exceptionsMore)
    }

    @Test
    fun unknownCountsAndNotesOnlyWhenAsked() {
        val doses = listOf(
            dose("A", ms(12, 8), DoseStatus.UNKNOWN, note = "private text"),
            dose("A", ms(12, 16), DoseStatus.SKIPPED, note = "nausea"),
        )
        val input = ReportInput(listOf(med("A")), doses)
        val r = build(input, 12, 12)
        assertEquals(1, r.medications.single().counts!!.unknown)
        assertTrue(r.exceptions.all { it.note == null })
        val withNotes = build(input, 12, 12, notes = true)
        assertEquals(listOf("private text", "nausea"), withNotes.exceptions.map { it.note })
    }

    @Test
    fun amountSnapshotChangesAreListed() {
        val m = med("A", amount = 0.5) // the medication's CURRENT amount is ½
        val doses = listOf(
            dose("A", ms(12, 8), DoseStatus.TAKEN, amount = 1.0),
            dose("A", ms(12, 16), DoseStatus.TAKEN, amount = 1.0),
            dose("A", ms(13, 0), DoseStatus.TAKEN, amount = 0.5),
        )
        val r = build(ReportInput(listOf(m), doses), 12, 13)
        val spans = r.medications.single().amounts
        assertEquals(listOf(1.0, 0.5), spans.map { it.amount })
        assertEquals(ms(13, 0), spans[1].fromMs)
        // Nothing logged: the current amount, no date.
        val none = build(ReportInput(listOf(m), listOf(dose("A", ms(12, 8)))), 12, 12)
        assertEquals(0.5, none.medications.single().amounts.single().amount)
        assertNull(none.medications.single().amounts.single().fromMs)
    }

    @Test
    fun exceptionsAreCapped() {
        val doses = (0 until 70).map { dose("A", ms(1, 0) + it * hour) }
        val r = build(ReportInput(listOf(med("A")), doses), 1, 10, now = ms(10, 0))
        assertEquals(DoctorReport.MAX_EXCEPTIONS, r.exceptions.size)
        assertEquals(10, r.exceptionsMore)
        assertEquals(70, r.medications.single().counts!!.notLogged)
    }

    // ---------------- as needed ----------------

    @Test
    fun prnOverridesAreRecomputedFromHistory() {
        val m = med("P", prnRule)
        val doses = listOf(
            prn("P", ms(10, 8)),
            prn("P", ms(10, 10), note = "Registrada antes del intervalo mínimo"), // 2 h after: too soon (min 6 h)
            prn("P", ms(10, 16)),
            prn("P", ms(10, 22)),
            prn("P", ms(11, 4)), // 6 h after: fine; but the 5th in 24 h (max 4)
            prn("P", ms(11, 20)),
        )
        val r = build(ReportInput(listOf(m), doses), 10, 11)
        val p = r.asNeeded.single()
        assertEquals(6, p.total)
        assertEquals(2, p.daysUsed)
        assertEquals(listOf(4, 2), p.perDay.map { it.count })
        assertEquals(5, p.maxIn24h)
        assertEquals(2, p.overrides.size)
        val (soon, over) = p.overrides
        assertEquals(ms(10, 10), soon.at)
        assertTrue(soon.tooSoon && !soon.overMax)
        assertEquals(2 * hour, soon.gapMs)
        assertEquals(360, soon.minIntervalMinutes)
        assertEquals(ms(11, 4), over.at)
        assertTrue(over.overMax && !over.tooSoon)
        assertEquals(5, over.countIn24h)
        assertEquals(4, over.maxPerDay)
        // Notes never leak by default; and the override doesn't come from the note.
        assertTrue(p.doses.all { it.note == null })
        // An as-needed medicine has no adherence counts.
        assertNull(r.medications.single().counts)
        assertEquals(ScheduleSummary.AsNeeded(360, 4), r.medications.single().schedule)
    }

    @Test
    fun prnFirstDoseInRangeIsCheckedAgainstHistoryBeforeIt() {
        val m = med("P", prnRule)
        val doses = listOf(prn("P", ms(9, 23)), prn("P", ms(10, 1)))
        val r = build(ReportInput(listOf(m), doses), 10, 10)
        val p = r.asNeeded.single()
        assertEquals(1, p.total)
        assertEquals(2 * hour, p.overrides.single().gapMs)
        // Deleted (undone) as-needed rows don't count.
        val undone = build(ReportInput(listOf(m), listOf(prn("P", ms(9, 23)).copy(deleted = true), prn("P", ms(10, 1)))), 10, 10)
        assertTrue(undone.asNeeded.single().overrides.isEmpty())
    }

    @Test
    fun activePrnWithoutUseStillListed() {
        val r = build(ReportInput(listOf(med("P", prnRule)), emptyList()), 10, 11)
        assertEquals(0, r.asNeeded.single().total)
        assertEquals(CourseStatus.ACTIVE, r.medications.single().status)
    }

    // ---------------- vitals ----------------

    @Test
    fun fahrenheitEntryShownInCelsius() {
        val v = listOf(
            temp(ms(12, 8), 38.38, enteredF = 101.1),
            // Only the typed °F value known (no canonical °C).
            temp(ms(12, 9), null, enteredF = 100.4).copy(temperatureC = null),
        )
        val t = assertNotNull(build(ReportInput(emptyList(), emptyList(), vitals = v), 12, 12).temperature)
        assertEquals(38.4, t.readings[0].celsius)
        assertEquals(101.1, t.readings[0].enteredF)
        assertEquals(38.0, t.readings[1].celsius)
        assertEquals(100.4, t.readings[1].enteredF)
        val c = build(ReportInput(emptyList(), emptyList(), vitals = listOf(temp(ms(12, 8), 37.2))), 12, 12).temperature!!
        assertNull(c.readings.single().enteredF)
    }

    @Test
    fun feverEpisodesAndDailyMinMax() {
        val v = listOf(
            temp(ms(12, 8), 37.2),
            temp(ms(12, 14), 38.6),
            temp(ms(12, 18), 39.1, after = false),
            temp(ms(12, 20), 37.6, after = true), // masked by a fever reducer: same episode if fever returns < 12 h
            temp(ms(12, 23), 38.38, enteredF = 101.1, after = true),
            temp(ms(13, 7), 37.0),
            temp(ms(14, 10), 38.0), // ≥ 38.0 counts; > 12 h later = a new episode
            temp(ms(14, 12), 37.9),
        )
        val t = assertNotNull(build(ReportInput(emptyList(), emptyList(), vitals = v), 12, 14).temperature)
        assertEquals(2, t.episodes.size)
        val e = t.episodes[0]
        assertEquals(ms(12, 14), e.start)
        assertEquals(ms(12, 23), e.lastFeverAt)
        assertEquals(ms(13, 7), e.endedAt)
        assertEquals(39.1, e.peak.celsius)
        assertEquals(3, e.readings)
        assertEquals(1, e.afterAntipyretic)
        assertEquals(ms(14, 12), t.episodes[1].endedAt)
        assertEquals(ms(14, 10), t.lastFeverAt)
        assertEquals(listOf(day(12), day(13), day(14)), t.days.map { it.date })
        assertEquals(37.2, t.days[0].min.celsius)
        assertEquals(39.1, t.days[0].max.celsius)
        assertEquals(5, t.days[0].readings)
        assertEquals(37.0, t.min.celsius)

        val noFever = build(ReportInput(emptyList(), emptyList(), vitals = listOf(temp(ms(12, 8), 37.9))), 12, 12).temperature!!
        assertTrue(noFever.episodes.isEmpty())
        assertNull(noFever.lastFeverAt)
    }

    @Test
    fun feverStillOngoingHasNoEnd() {
        val t = build(ReportInput(emptyList(), emptyList(), vitals = listOf(temp(ms(12, 8), 38.5))), 12, 12).temperature!!
        assertNull(t.episodes.single().endedAt)
    }

    @Test
    fun bloodPressureMarksAreFactual() {
        val v = listOf(bp(ms(12, 8), 145, 95), bp(ms(12, 9), 110, 70), bp(ms(12, 10), 85, 55), bp(ms(12, 11), 120, 91), bp(ms(12, 12), null, null, spo2 = 92))
        val o = assertNotNull(build(ReportInput(emptyList(), emptyList(), vitals = v), 12, 12).otherVitals)
        assertEquals(listOf(Mark.HIGH, null, Mark.LOW, Mark.HIGH, null), o.rows.map { it.bpMark })
        assertEquals(listOf(false, false, false, false, true), o.rows.map { it.spo2Low })
        assertEquals(5, o.total)
        assertEquals(115, o.systolic!!.median)
        assertEquals(4, o.bpReadings)
        assertEquals(2, o.bpHigh)
        assertEquals(1, o.bpLow)
        // A temperature-only reading isn't a BP row.
        assertNull(build(ReportInput(emptyList(), emptyList(), vitals = listOf(temp(ms(12, 8), 37.0))), 12, 12).otherVitals)
    }

    @Test
    fun manyVitalsAreSummarised() {
        val v = (0 until 30).map { bp(ms(1, 0) + it * hour, 100 + it, 70) }
        val o = build(ReportInput(emptyList(), emptyList(), vitals = v), 1, 3).otherVitals!!
        assertTrue(o.truncated)
        assertEquals(30, o.total)
        assertEquals(10, o.rows.size)
        assertEquals(100, o.systolic!!.min)
        assertEquals(129, o.systolic!!.max)
    }

    // ---------------- range ----------------

    @Test
    fun rangeBoundariesInMexicoCity() {
        val doses = listOf(
            dose("A", ms(11, 23, 59), DoseStatus.TAKEN), // previous local day
            dose("A", ms(12, 0, 0), DoseStatus.TAKEN), // first instant of the day
            dose("A", ms(12, 23, 30), DoseStatus.TAKEN), // 05:30 UTC on the 13th, still the 12th in Mexico City
            dose("A", ms(13, 0, 0), DoseStatus.TAKEN), // next local day
        )
        val r = build(ReportInput(listOf(med("A")), doses), 12, 12)
        assertEquals(ms(12, 0), r.fromMs)
        assertEquals(Instant.parse("2026-12-12T06:00:00Z").toEpochMilliseconds(), r.fromMs)
        assertEquals(ms(13, 0), r.endMs)
        assertEquals(2, r.medications.single().counts!!.due)
        assertEquals(day(12), DoctorReport.dateOf(ms(12, 23, 30), MX))
        // Reversed dates are swapped, not empty.
        assertEquals(2, DoctorReport.build(ReportInput(listOf(med("A")), doses), day(12), day(12), MX, ms(20, 0)).medications.single().counts!!.due)
        assertEquals(4, DoctorReport.build(ReportInput(listOf(med("A")), doses), day(13), day(11), MX, ms(20, 0)).medications.single().counts!!.due)
    }

    @Test
    fun rangeAcrossDstFallBackIsOneLocalDay() {
        // Tijuana falls back on 2026-11-01: that local day is 25 h long.
        val tj = TimeZone.of("America/Tijuana")
        fun t(d: Int, h: Int, m: Int = 0) = LocalDateTime(2026, 11, d, h, m).toInstant(tj).toEpochMilliseconds()
        val doses = listOf(dose("A", t(1, 0, 30), DoseStatus.TAKEN), dose("A", t(1, 23, 30), DoseStatus.TAKEN), dose("A", t(2, 0, 10), DoseStatus.TAKEN))
        val r = DoctorReport.build(ReportInput(listOf(med("A")), doses), LocalDate(2026, 11, 1), LocalDate(2026, 11, 1), tj, t(5, 0))
        assertEquals(25 * hour, r.endMs - r.fromMs)
        assertEquals(2, r.medications.single().counts!!.due)
    }

    @Test
    fun futureIsNeverCounted() {
        val doses = listOf(dose("A", ms(12, 8), DoseStatus.TAKEN), dose("A", ms(12, 16)), dose("A", ms(13, 0)))
        val r = build(ReportInput(listOf(med("A")), doses), 12, 13, now = ms(12, 12))
        val c = r.medications.single().counts!!
        assertEquals(1, c.due)
        assertEquals(0, c.notLogged)
        assertEquals(CourseStatus.ACTIVE, r.medications.single().status)
    }

    @Test
    fun emptyRange() {
        val input = ReportInput(
            listOf(med("A")), listOf(dose("A", ms(1, 8), DoseStatus.TAKEN)),
            vitals = listOf(temp(ms(1, 9), 38.5)),
        )
        val r = build(input, 12, 13)
        assertTrue(r.isEmpty)
        assertTrue(r.medications.isEmpty())
        assertTrue(r.exceptions.isEmpty())
        assertNull(r.temperature)
        val nothing = build(ReportInput(emptyList(), emptyList()), 12, 13)
        assertTrue(nothing.isEmpty)
    }

    @Test
    fun removedMedicationKeepsLoggedHistoryOnly() {
        val gone = med("A", deleted = true)
        val withLog = build(ReportInput(listOf(gone), listOf(dose("A", ms(12, 8), DoseStatus.TAKEN), dose("A", ms(12, 16), deleted = true))), 12, 12)
        assertEquals(CourseStatus.REMOVED, withLog.medications.single().status)
        assertEquals(1, withLog.medications.single().counts!!.due)
        val noLog = build(ReportInput(listOf(gone), listOf(dose("A", ms(12, 16), deleted = true))), 12, 12)
        assertTrue(noLog.medications.isEmpty())
    }

    // ---------------- care plan & questions ----------------

    private fun ins(id: String, kind: InstructionKind, text: String, done: Boolean = false, answer: String = "", end: String? = null, deleted: Boolean = false) =
        InstructionEntity(id = id, kind = kind, text = text, done = done, answer = answer, endDate = end, updatedAt = 1, updatedBy = "t", deleted = deleted)

    @Test
    fun questionsOpenAndAnswered() {
        val i = listOf(
            ins("q1", InstructionKind.QUESTION, "Can I exercise? ¿Señal añadida?"),
            ins("q2", InstructionKind.QUESTION, "Take with food?", done = true, answer = "Yes"),
            ins("q3", InstructionKind.QUESTION, "Deleted one", deleted = true),
            ins("q4", InstructionKind.QUESTION, "  "),
            ins("i1", InstructionKind.ISOLATION, "Stay home", end = "2026-12-18"),
            ins("i2", InstructionKind.DIET, "Old diet", end = "2026-12-01"),
            ins("i3", InstructionKind.GENERAL, "Drink water"),
        )
        val a = listOf(
            AppointmentEntity(id = "a1", title = "Follow-up", date = "2026-12-18", time = "10:30", updatedAt = 1, updatedBy = "t"),
            AppointmentEntity(id = "a2", title = "Old visit", date = "2026-12-02", updatedAt = 1, updatedBy = "t"),
        )
        val r = build(ReportInput(emptyList(), emptyList(), instructions = i, appointments = a), 10, 13)
        assertEquals(listOf("Can I exercise? ¿Señal añadida?"), r.openQuestions.map { it.text })
        assertEquals("Yes", r.answeredQuestions.single().answer)
        assertEquals(listOf("Stay home", "Drink water"), r.carePlan.map { it.text })
        assertEquals(listOf("Follow-up"), r.appointments.map { it.title })
        assertEquals(day(2), DoctorReport.lastAppointmentBefore(a, day(13)))
        assertTrue(!r.isEmpty)
    }

    // ---------------- presets ----------------

    @Test
    fun courseStartPreset() {
        val doses = listOf(
            dose("A", ms(5, 8), DoseStatus.TAKEN), dose("A", ms(25, 8)), // active course from the 5th
            dose("B", ms(8, 8), DoseStatus.TAKEN), dose("B", ms(22, 8)), // active from the 8th
            dose("C", ms(1, 8), DoseStatus.TAKEN), dose("C", ms(3, 8), DoseStatus.TAKEN), // ended
        )
        val meds = listOf(med("A"), med("B"), med("C"))
        assertEquals(day(5), DoctorReport.courseStart(ReportInput(meds, doses), MX, ms(13, 0)))
        // All ended: the most recent course and those overlapping it.
        assertEquals(day(5), DoctorReport.courseStart(ReportInput(meds, doses), MX, ms(30, 0)))
        assertNull(DoctorReport.courseStart(ReportInput(emptyList(), emptyList()), MX, ms(13, 0)))
    }

    @Test
    fun scheduleSummaries() {
        val times = med("T", ScheduleRule.TimesOfDay(day(10), listOf(LocalTime(20, 0), LocalTime(8, 0))))
        val r = build(ReportInput(listOf(times, med("A")), listOf(dose("T", ms(12, 8)), dose("A", ms(12, 8)))), 12, 12)
        assertEquals(ScheduleSummary.Interval(480), r.medications.first { it.id == "A" }.schedule)
        assertEquals(ScheduleSummary.Times(listOf(LocalTime(8, 0), LocalTime(20, 0))), r.medications.first { it.id == "T" }.schedule)
    }

    // ---------------- pagination plan ----------------

    @Test
    fun pagePlanBreaksAndRepeatsTableHeaders() {
        val b = listOf(
            PagePlan.Block(30f, keepWithNext = true), // 0 heading
            PagePlan.Block(20f, keepWithNext = true, tableId = 1, isTableHeader = true), // 1 header
            PagePlan.Block(25f, tableId = 1), PagePlan.Block(25f, tableId = 1), PagePlan.Block(25f, tableId = 1), // 2..4 rows
            PagePlan.Block(30f, keepWithNext = true), // 5 heading
            PagePlan.Block(35f), // 6 paragraph
        )
        val pages = PagePlan.plan(b, pageHeight = 110f)
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(1, 4, 5, 6)), pages.map { p -> p.map { it.index } })
        assertTrue(pages[1][0].repeatedHeader)
        assertEquals(listOf(0f, 20f, 45f, 75f), pages[1].map { it.y })
    }

    @Test
    fun pagePlanKeepsHeadingWithNextBlock() {
        val b = listOf(PagePlan.Block(80f), PagePlan.Block(20f, keepWithNext = true), PagePlan.Block(30f))
        val pages = PagePlan.plan(b, 110f)
        assertEquals(listOf(listOf(0), listOf(1, 2)), pages.map { p -> p.map { it.index } })
        // An oversized block gets its own page; an empty document is one empty page.
        assertEquals(3, PagePlan.plan(listOf(PagePlan.Block(10f), PagePlan.Block(500f), PagePlan.Block(10f)), 110f).size)
        assertEquals(1, PagePlan.plan(emptyList(), 110f).size)
    }
}
