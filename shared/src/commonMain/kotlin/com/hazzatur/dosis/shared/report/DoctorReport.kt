package com.hazzatur.dosis.shared.report

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt
import kotlin.time.Instant

/** Everything the report may draw from (all rows, tombstones included; the builder filters). */
data class ReportInput(
    val medications: List<MedicationEntity>,
    val doses: List<DoseEntity>,
    val vitals: List<VitalEntity> = emptyList(),
    val instructions: List<InstructionEntity> = emptyList(),
    val appointments: List<AppointmentEntity> = emptyList(),
)

/** How a medication is scheduled, language-neutral (the writer puts it in words). */
sealed interface ScheduleSummary {
    data class Interval(val everyMinutes: Int) : ScheduleSummary
    data class Times(val times: List<LocalTime>) : ScheduleSummary
    data class AsNeeded(val minIntervalMinutes: Int?, val maxPerDay: Int?) : ScheduleSummary
    data object Unknown : ScheduleSummary
}

enum class CourseStatus { ACTIVE, COMPLETED, STOPPED, REMOVED }

/** An amount as logged; [fromMs] = first logged dose with it (null = the medication's current amount, nothing logged). */
data class AmountSpan(val amount: Double, val unit: String, val fromMs: Long?)

/**
 * Scheduled doses whose planned time is in the range and not in the future. Counts, never percentages.
 * [due] = [onTime] + [late] + [skipped] + [unknown] + [notLogged].
 */
data class DoseCounts(val due: Int, val onTime: Int, val late: Int, val skipped: Int, val unknown: Int, val notLogged: Int)

data class MedReport(
    val id: String,
    val name: String,
    val strength: String,
    val instructions: String,
    val schedule: ScheduleSummary,
    /** Amounts in time order; more than one = the amount changed within the range. */
    val amounts: List<AmountSpan>,
    val firstDoseDate: LocalDate?,
    val lastDoseDate: LocalDate?,
    val status: CourseStatus,
    val stoppedAt: Long?,
    /** Null for as-needed medicines (see [PrnReport]). */
    val counts: DoseCounts?,
)

enum class ExceptionKind { LATE, SKIPPED, UNKNOWN, NOT_LOGGED }

data class DoseException(
    val medName: String,
    val strength: String,
    val plannedAt: Long,
    val kind: ExceptionKind,
    val actualAt: Long?,
    /** For LATE: actual − planned. */
    val delayMs: Long?,
    /** Only when notes are included. */
    val note: String?,
)

data class PrnDose(val at: Long, val amount: Double, val unit: String, val note: String?)
data class DayCount(val date: LocalDate, val count: Int)

/**
 * An as-needed dose that broke a rule, worked out again from the data (never from the note text, which is
 * in whatever language the phone had). [gapMs] set = taken sooner than [minIntervalMinutes] after the previous
 * dose; [countIn24h] set = more than [maxPerDay] doses in the rolling 24 h ending at this one.
 */
data class PrnOverride(
    val at: Long,
    val gapMs: Long?,
    val minIntervalMinutes: Int?,
    val countIn24h: Int?,
    val maxPerDay: Int?,
) {
    val tooSoon: Boolean get() = gapMs != null
    val overMax: Boolean get() = countIn24h != null
}

data class PrnReport(
    val medId: String,
    val name: String,
    val strength: String,
    val minIntervalMinutes: Int?,
    val maxPerDay: Int?,
    val doses: List<PrnDose>,
    val perDay: List<DayCount>,
    /** Most doses in any rolling 24 h within the range. */
    val maxIn24h: Int,
    val overrides: List<PrnOverride>,
) {
    val total: Int get() = doses.size
    val daysUsed: Int get() = perDay.size
}

/** One temperature reading: [celsius] rounded to 0.1; [enteredF] when it was typed in °F. */
data class TempReading(val at: Long, val celsius: Double, val enteredF: Double?, val afterAntipyretic: Boolean)

data class TempDay(val date: LocalDate, val min: TempReading, val max: TempReading, val readings: Int)

/**
 * Readings ≥ [DoctorReport.FEVER_C]; fever readings less than [DoctorReport.FEVER_JOIN_GAP_MS] apart are one
 * episode. [endedAt] = first reading below the threshold after the episode's last fever reading (null if none yet).
 */
data class FeverEpisode(
    val start: Long,
    val lastFeverAt: Long,
    val endedAt: Long?,
    val peak: TempReading,
    val readings: Int,
    val afterAntipyretic: Int,
)

data class TemperatureReport(
    val readings: List<TempReading>,
    val days: List<TempDay>,
    val min: TempReading,
    val max: TempReading,
    val episodes: List<FeverEpisode>,
    val lastFeverAt: Long?,
)

enum class Mark { HIGH, LOW }

data class VitalRow(
    val at: Long,
    val systolic: Int?,
    val diastolic: Int?,
    val pulse: Int?,
    val spo2: Int?,
    /** Factual comparison with [DoctorReport]'s simple thresholds; never a diagnosis. */
    val bpMark: Mark?,
    val spo2Low: Boolean,
)

data class Stat(val min: Int, val median: Int, val max: Int)

data class OtherVitalsReport(
    /** Every reading when there are at most [DoctorReport.MAX_VITAL_ROWS]; else the highest and lowest. */
    val rows: List<VitalRow>,
    val total: Int,
    val truncated: Boolean,
    val systolic: Stat?,
    val diastolic: Stat?,
    val pulse: Stat?,
    val spo2: Stat?,
    /** Readings with a blood pressure, and how many of them are marked (all readings, not only [rows]). */
    val bpReadings: Int = 0,
    val bpHigh: Int = 0,
    val bpLow: Int = 0,
)

data class Question(val text: String, val answer: String)

data class DoctorReportModel(
    /** Inclusive local dates. */
    val from: LocalDate,
    val to: LocalDate,
    val fromMs: Long,
    /** Exclusive end of the range (start of the day after [to]). */
    val endMs: Long,
    val generatedAtMs: Long,
    val zoneId: String,
    val medications: List<MedReport>,
    val exceptions: List<DoseException>,
    /** Exceptions beyond [DoctorReport.MAX_EXCEPTIONS], not listed. */
    val exceptionsMore: Int,
    val asNeeded: List<PrnReport>,
    val temperature: TemperatureReport?,
    val otherVitals: OtherVitalsReport?,
    val openQuestions: List<Question>,
    val answeredQuestions: List<Question>,
    /** Active care-plan instructions (not questions). */
    val carePlan: List<InstructionEntity>,
    /** Appointments in the range or later. */
    val appointments: List<AppointmentEntity>,
) {
    val hasDoses: Boolean get() = medications.isNotEmpty()
    val isEmpty: Boolean
        get() = medications.isEmpty() && temperature == null && otherVitals == null && openQuestions.isEmpty() &&
            answeredQuestions.isEmpty() && carePlan.isEmpty() && appointments.isEmpty()
}

/**
 * Builds the "Share with doctor" report from the database rows. Pure and deterministic: the caller passes the
 * zone and the clock. Nothing here is localized; the Android writer turns the model into words.
 */
object DoctorReport {
    /** Taken more than this after the planned time = late (same as [DoseLogic.LATE_AFTER]). */
    val LATE_AFTER_MS: Long = DoseLogic.LATE_AFTER.inWholeMilliseconds
    const val FEVER_C = 38.0
    const val FEVER_JOIN_GAP_MS = 12 * 60 * 60_000L
    const val BP_HIGH_SYSTOLIC = 140
    const val BP_HIGH_DIASTOLIC = 90
    const val BP_LOW_SYSTOLIC = 90
    const val BP_LOW_DIASTOLIC = 60
    const val SPO2_LOW = 94
    const val MAX_EXCEPTIONS = 60
    const val MAX_VITAL_ROWS = 20
    private const val DAY_MS = 24 * 60 * 60_000L

    fun build(
        input: ReportInput,
        from: LocalDate,
        to: LocalDate,
        zone: TimeZone,
        nowMs: Long,
        includeNotes: Boolean = false,
    ): DoctorReportModel {
        val (lo, hi) = if (from <= to) from to to else to to from
        val fromMs = lo.atStartOfDayIn(zone).toEpochMilliseconds()
        val endMs = hi.plus(DatePeriod(days = 1)).atStartOfDayIn(zone).toEpochMilliseconds()
        // Nothing after "now" is reported (future plans are not doses).
        val pastEnd = minOf(endMs, nowMs + 1)
        fun inPast(t: Long) = t in fromMs until pastEnd
        fun note(s: String) = if (includeNotes) s.trim().ifBlank { null } else null

        val liveDoses = input.doses.filter { !it.deleted }
        val dosesByMed = liveDoses.groupBy { it.medicationId }
        val specs = input.medications.associate { it.id to specOf(it) }

        val medReports = mutableListOf<MedReport>()
        val exceptions = mutableListOf<DoseException>()
        val prnReports = mutableListOf<PrnReport>()

        for (med in input.medications) {
            val mine = dosesByMed[med.id].orEmpty()
            val spec = specs[med.id]
            val prnRule = spec?.rule as? ScheduleRule.AsNeeded
            val scheduled = mine.filterNot(DoseLogic::isAsNeeded)
            val prnRows = mine.filter { DoseLogic.isAsNeeded(it) && it.status == DoseStatus.TAKEN }
            val scheduledInRange = scheduled.filter { inPast(it.plannedAt) }
            val prnInRange = prnRows.filter { inPast(takenAt(it)) }.sortedBy(::takenAt)
            val loggedInRange = (scheduledInRange.filter { it.status != DoseStatus.PLANNED } + prnInRange)
            // A removed medication keeps its logged history; it only appears when something was logged.
            val relevant = if (med.deleted) loggedInRange.isNotEmpty()
            else scheduled.any { it.plannedAt in fromMs until endMs } || prnInRange.isNotEmpty() ||
                (prnRule != null && courseStatus(med, spec, scheduled, zone, nowMs) == CourseStatus.ACTIVE)
            if (!relevant) continue

            val counts = if (prnRule != null) null else countsOf(scheduledInRange)
            val firstPlanned = (scheduled.map { it.plannedAt } + prnRows.map(::takenAt)).minOrNull()
            val lastPlanned = (scheduled.map { it.plannedAt } + prnRows.map(::takenAt)).maxOrNull()
            medReports += MedReport(
                id = med.id, name = med.name, strength = med.strength, instructions = med.instructions,
                schedule = summaryOf(spec),
                amounts = amountSpans(loggedInRange.sortedBy(::takenAt), med),
                firstDoseDate = firstPlanned?.let { dateOf(it, zone) },
                lastDoseDate = lastPlanned?.let { dateOf(it, zone) },
                status = courseStatus(med, spec, scheduled, zone, nowMs),
                stoppedAt = med.stoppedAt,
                counts = counts,
            )
            if (prnRule == null) {
                scheduledInRange.sortedBy { it.plannedAt }.forEach { d ->
                    val kind = exceptionKind(d) ?: return@forEach
                    exceptions += DoseException(
                        medName = med.name, strength = med.strength, plannedAt = d.plannedAt, kind = kind,
                        actualAt = d.actualAt.takeIf { d.status == DoseStatus.TAKEN },
                        delayMs = if (kind == ExceptionKind.LATE) takenAt(d) - d.plannedAt else null,
                        note = note(d.note),
                    )
                }
            }
            if (prnRule != null || prnInRange.isNotEmpty()) {
                prnReports += prnReport(med, prnRule, mine.filter { it.status == DoseStatus.TAKEN }, prnInRange, zone, ::note)
            }
        }

        val sortedExceptions = exceptions.sortedWith(compareBy({ it.plannedAt }, { it.medName.lowercase() }))
        val liveVitals = input.vitals.filter { !it.deleted && inPast(it.takenAt) }.sortedBy { it.takenAt }
        val liveInstructions = input.instructions.filter { !it.deleted }
        val questions = liveInstructions.filter { it.kind == InstructionKind.QUESTION && it.text.isNotBlank() }
        val fromIso = lo.toString()

        return DoctorReportModel(
            from = lo, to = hi, fromMs = fromMs, endMs = endMs, generatedAtMs = nowMs, zoneId = zone.id,
            medications = medReports.sortedWith(compareBy({ it.schedule is ScheduleSummary.AsNeeded }, { it.name.lowercase() })),
            exceptions = sortedExceptions.take(MAX_EXCEPTIONS),
            exceptionsMore = (sortedExceptions.size - MAX_EXCEPTIONS).coerceAtLeast(0),
            asNeeded = prnReports.sortedBy { it.name.lowercase() },
            temperature = temperatureReport(liveVitals, zone),
            otherVitals = otherVitalsReport(liveVitals),
            openQuestions = questions.filter { !it.done }.map { Question(it.text.trim(), "") },
            answeredQuestions = questions.filter { it.done }.map { Question(it.text.trim(), it.answer.trim()) },
            carePlan = liveInstructions
                .filter { it.kind != InstructionKind.QUESTION && it.text.isNotBlank() && (it.endDate == null || it.endDate >= fromIso) }
                .sortedWith(compareBy({ it.kind.ordinal }, { it.startDate ?: "" })),
            appointments = input.appointments.filter { !it.deleted && it.date >= fromIso }.sortedWith(compareBy({ it.date }, { it.time ?: "" })),
        )
    }

    /**
     * Default start of the "This course" preset: the earliest first dose of the scheduled courses that are
     * still active; when none is, of the courses that overlap the most recently ended one. Null if there are none.
     */
    fun courseStart(input: ReportInput, zone: TimeZone, nowMs: Long): LocalDate? {
        val live = input.doses.filter { !it.deleted }
        data class Course(val first: Long, val last: Long, val active: Boolean)
        val courses = input.medications.filter { !it.deleted }.mapNotNull { m ->
            val spec = specOf(m)
            if (spec?.rule is ScheduleRule.AsNeeded) return@mapNotNull null
            val planned = live.filter { it.medicationId == m.id && !DoseLogic.isAsNeeded(it) }.map { it.plannedAt }
            if (planned.isEmpty()) return@mapNotNull null
            val last = minOf(planned.max(), m.stoppedAt ?: Long.MAX_VALUE)
            Course(planned.min(), last, m.stoppedAt == null && planned.max() >= nowMs)
        }
        if (courses.isEmpty()) return null
        val active = courses.filter { it.active }
        val chosen = if (active.isNotEmpty()) active else {
            val latest = courses.maxBy { it.last }
            courses.filter { it.last >= latest.first && it.first <= latest.last }
        }
        return dateOf(chosen.minOf { it.first }, zone)
    }

    /** "Since last appointment": the latest appointment date before [today], if any. */
    fun lastAppointmentBefore(appointments: List<AppointmentEntity>, today: LocalDate): LocalDate? =
        appointments.filter { !it.deleted }.mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
            .filter { it < today }.maxOrNull()

    // ---------- pieces ----------

    private fun specOf(m: MedicationEntity): ScheduleSpec? =
        runCatching { DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), m.scheduleJson) }.getOrNull()

    private fun takenAt(d: DoseEntity): Long = d.actualAt ?: d.plannedAt

    fun dateOf(ms: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date

    private fun summaryOf(spec: ScheduleSpec?): ScheduleSummary = when (val r = spec?.rule) {
        is ScheduleRule.Interval -> ScheduleSummary.Interval(r.everyMinutes)
        is ScheduleRule.TimesOfDay -> ScheduleSummary.Times(r.times.sorted())
        is ScheduleRule.AsNeeded -> ScheduleSummary.AsNeeded(r.minIntervalMinutes?.takeIf { it > 0 }, r.maxPerDay?.takeIf { it > 0 })
        null -> ScheduleSummary.Unknown
    }

    private fun courseStatus(med: MedicationEntity, spec: ScheduleSpec?, scheduled: List<DoseEntity>, zone: TimeZone, nowMs: Long): CourseStatus {
        if (med.deleted) return CourseStatus.REMOVED
        if (med.stoppedAt != null) return CourseStatus.STOPPED
        if (spec?.rule is ScheduleRule.AsNeeded) {
            val end = spec.end
            return if (end is EndCondition.Until && end.date < dateOf(nowMs, zone)) CourseStatus.COMPLETED else CourseStatus.ACTIVE
        }
        val last = scheduled.maxOfOrNull { it.plannedAt } ?: return CourseStatus.ACTIVE
        return if (last < nowMs) CourseStatus.COMPLETED else CourseStatus.ACTIVE
    }

    private fun isLate(d: DoseEntity) = d.status == DoseStatus.TAKEN && takenAt(d) - d.plannedAt > LATE_AFTER_MS

    private fun countsOf(doses: List<DoseEntity>) = DoseCounts(
        due = doses.size,
        onTime = doses.count { it.status == DoseStatus.TAKEN && !isLate(it) },
        late = doses.count(::isLate),
        skipped = doses.count { it.status == DoseStatus.SKIPPED },
        unknown = doses.count { it.status == DoseStatus.UNKNOWN },
        notLogged = doses.count { it.status == DoseStatus.PLANNED },
    )

    private fun exceptionKind(d: DoseEntity): ExceptionKind? = when (d.status) {
        DoseStatus.TAKEN -> if (isLate(d)) ExceptionKind.LATE else null
        DoseStatus.SKIPPED -> ExceptionKind.SKIPPED
        DoseStatus.UNKNOWN -> ExceptionKind.UNKNOWN
        DoseStatus.PLANNED -> ExceptionKind.NOT_LOGGED
    }

    private fun amountSpans(logged: List<DoseEntity>, med: MedicationEntity): List<AmountSpan> {
        if (logged.isEmpty()) return listOf(AmountSpan(med.doseAmount, med.doseUnit, null))
        val out = mutableListOf<AmountSpan>()
        for (d in logged) {
            val a = DoseLogic.amountOf(d, med)
            val u = DoseLogic.unitOf(d, med)
            val last = out.lastOrNull()
            if (last == null || last.amount != a || last.unit != u) out += AmountSpan(a, u, takenAt(d))
        }
        return out
    }

    /**
     * Replays the as-needed rules over the history: [taken] = every TAKEN dose of the medication (scheduled or
     * as-needed, also before the range, so the first dose in the range is checked against the one before it).
     */
    private fun prnReport(
        med: MedicationEntity,
        rule: ScheduleRule.AsNeeded?,
        taken: List<DoseEntity>,
        inRange: List<DoseEntity>,
        zone: TimeZone,
        note: (String) -> String?,
    ): PrnReport {
        val minInterval = rule?.minIntervalMinutes?.takeIf { it > 0 }
        val maxPerDay = rule?.maxPerDay?.takeIf { it > 0 }
        val all = taken.sortedWith(compareBy({ takenAt(it) }, { it.id }))
        val times = all.map(::takenAt)
        val overrides = mutableListOf<PrnOverride>()
        var maxIn24h = 0
        for (d in inRange) {
            val t = takenAt(d)
            val idx = all.indexOfFirst { it.id == d.id }
            val prev = if (idx > 0) times[idx - 1] else null
            // The rolling 24 h ending at this dose, this dose included.
            val window = times.withIndex().count { (i, x) -> x > t - DAY_MS && (x < t || (x == t && i <= idx)) }
            maxIn24h = maxOf(maxIn24h, window)
            val gap = prev?.let { t - it }
            val tooSoon = minInterval != null && gap != null && gap < minInterval * 60_000L
            val overMax = maxPerDay != null && window > maxPerDay
            if (tooSoon || overMax) overrides += PrnOverride(
                at = t, gapMs = gap.takeIf { tooSoon }, minIntervalMinutes = minInterval.takeIf { tooSoon },
                countIn24h = window.takeIf { overMax }, maxPerDay = maxPerDay.takeIf { overMax },
            )
        }
        return PrnReport(
            medId = med.id, name = med.name, strength = med.strength,
            minIntervalMinutes = minInterval, maxPerDay = maxPerDay,
            doses = inRange.map { PrnDose(takenAt(it), DoseLogic.amountOf(it, med), DoseLogic.unitOf(it, med), note(it.note)) },
            perDay = inRange.groupBy { dateOf(takenAt(it), zone) }.map { (day, l) -> DayCount(day, l.size) }.sortedBy { it.date },
            maxIn24h = maxIn24h,
            overrides = overrides,
        )
    }

    /** °C rounded to 0.1, from the canonical value or, failing that, what was typed. */
    fun celsiusOf(v: VitalEntity): Double? {
        val c = v.temperatureC ?: v.temperatureEntered?.let { e ->
            if (v.temperatureUnit.equals("F", ignoreCase = true)) (e - 32.0) * 5.0 / 9.0 else e
        } ?: return null
        return (c * 10).roundToInt() / 10.0
    }

    private fun temperatureReport(vitals: List<VitalEntity>, zone: TimeZone): TemperatureReport? {
        val readings = vitals.mapNotNull { v ->
            val c = celsiusOf(v) ?: return@mapNotNull null
            val f = v.temperatureEntered.takeIf { v.temperatureUnit.equals("F", ignoreCase = true) }
            TempReading(v.takenAt, c, f, v.afterAntipyretic)
        }
        if (readings.isEmpty()) return null
        val days = readings.groupBy { dateOf(it.at, zone) }.map { (day, l) ->
            TempDay(day, l.minBy { it.celsius }, l.maxBy { it.celsius }, l.size)
        }.sortedBy { it.date }

        val episodes = mutableListOf<FeverEpisode>()
        var cur: MutableList<TempReading>? = null
        fun close(endedAt: Long?) {
            val e = cur ?: return
            episodes += FeverEpisode(e.first().at, e.last().at, endedAt, e.maxBy { it.celsius }, e.size, e.count { it.afterAntipyretic })
            cur = null
        }
        var pendingEnd: Long? = null
        for (r in readings) {
            val fever = r.celsius >= FEVER_C
            val c = cur
            if (fever) {
                if (c != null && r.at - c.last().at >= FEVER_JOIN_GAP_MS) close(pendingEnd)
                if (cur == null) { cur = mutableListOf(); pendingEnd = null }
                cur!!.add(r)
                pendingEnd = null
            } else if (c != null) {
                if (pendingEnd == null) pendingEnd = r.at
                if (r.at - c.last().at >= FEVER_JOIN_GAP_MS) close(pendingEnd)
            }
        }
        close(pendingEnd)

        return TemperatureReport(
            readings = readings, days = days,
            min = readings.minBy { it.celsius }, max = readings.maxBy { it.celsius },
            episodes = episodes,
            lastFeverAt = readings.lastOrNull { it.celsius >= FEVER_C }?.at,
        )
    }

    fun bpMark(systolic: Int?, diastolic: Int?): Mark? = when {
        (systolic != null && systolic >= BP_HIGH_SYSTOLIC) || (diastolic != null && diastolic >= BP_HIGH_DIASTOLIC) -> Mark.HIGH
        (systolic != null && systolic < BP_LOW_SYSTOLIC) || (diastolic != null && diastolic < BP_LOW_DIASTOLIC) -> Mark.LOW
        else -> null
    }

    private fun otherVitalsReport(vitals: List<VitalEntity>): OtherVitalsReport? {
        val rows = vitals.filter { it.systolic != null || it.diastolic != null || it.pulse != null || it.spo2 != null }.map {
            VitalRow(it.takenAt, it.systolic, it.diastolic, it.pulse, it.spo2, bpMark(it.systolic, it.diastolic), it.spo2 != null && it.spo2 < SPO2_LOW)
        }
        if (rows.isEmpty()) return null
        val truncated = rows.size > MAX_VITAL_ROWS
        val shown = if (!truncated) rows else {
            val bp = rows.filter { it.systolic != null }.sortedBy { it.systolic }
            (bp.take(5) + bp.takeLast(5) + rows.filter { it.spo2Low }).distinct().sortedBy { it.at }
        }
        return OtherVitalsReport(
            rows = shown, total = rows.size, truncated = truncated,
            systolic = stat(rows.mapNotNull { it.systolic }), diastolic = stat(rows.mapNotNull { it.diastolic }),
            pulse = stat(rows.mapNotNull { it.pulse }), spo2 = stat(rows.mapNotNull { it.spo2 }),
            bpReadings = rows.count { it.systolic != null || it.diastolic != null },
            bpHigh = rows.count { it.bpMark == Mark.HIGH }, bpLow = rows.count { it.bpMark == Mark.LOW },
        )
    }

    private fun stat(values: List<Int>): Stat? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val median = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        return Stat(s.first(), median, s.last())
    }
}
