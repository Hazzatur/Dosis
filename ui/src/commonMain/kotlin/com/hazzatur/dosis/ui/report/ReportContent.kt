package com.hazzatur.dosis.ui.report

import com.hazzatur.dosis.shared.report.CourseStatus
import com.hazzatur.dosis.shared.report.DoctorReport
import com.hazzatur.dosis.shared.report.DoctorReportModel
import com.hazzatur.dosis.shared.report.ExceptionKind
import com.hazzatur.dosis.shared.report.Mark
import com.hazzatur.dosis.shared.report.MedReport
import com.hazzatur.dosis.shared.report.ReportText
import com.hazzatur.dosis.shared.report.ScheduleSummary
import com.hazzatur.dosis.shared.report.Stat
import com.hazzatur.dosis.shared.report.TempReading
import com.hazzatur.dosis.shared.text.DoseUnits
import com.hazzatur.dosis.ui.text.fmt1
import com.hazzatur.dosis.ui.text.pad2
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Report language, chosen separately from the app language. */
enum class ReportLanguage(val tag: String) {
    EN("en"), ES("es-MX");

    /** ISO 639 language ("en", "es"): the [ReportText] table and the unit words. */
    val code: String get() = ReportText.lang(tag)

    companion object {
        /** The report language for a UI [language] ("es" → Spanish, anything else → English). */
        fun of(language: String): ReportLanguage = if (language.lowercase().startsWith("es")) ES else EN
    }
}

/**
 * Words, dates and numbers in the report's language ([ReportText], not the app's resources). Dates are dd/MM/yyyy
 * in Spanish, "MMM d, yyyy" in English; times are always 24 h (normal in clinical documents, whatever the phone's
 * setting). Decimals use a dot (as in Mexico).
 */
class ReportLocale(val language: ReportLanguage, val zone: TimeZone) {
    fun s(key: String, vararg args: Any): String = ReportText.s(language.code, key, *args)

    /** A plural in the report's language, chosen by [n]. */
    fun q(key: String, n: Int, vararg args: Any): String = ReportText.q(language.code, key, n, *args)

    private fun local(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)

    fun date(ms: Long): String = ReportText.date(language.code, local(ms).date)
    fun date(d: LocalDate): String = ReportText.date(language.code, d)
    fun date(iso: String): String = runCatching { date(LocalDate.parse(iso)) }.getOrDefault(iso)
    fun time(ms: Long): String = ReportText.time(local(ms))
    fun dateTime(ms: Long): String = date(ms) + " " + time(ms)

    fun celsius(c: Double): String = fmt1(c) + " °C"
    fun temp(r: TempReading): String = celsius(r.celsius) + (r.enteredF?.let { " (" + fmt1(it) + " °F)" } ?: "")
    /** "2 tablets" / "2 tabletas" in the report's language; unknown units as typed. */
    fun amount(a: Double, unit: String): String = DoseUnits.format(a, unit, language.code)

    /** "2 h 10 min", "45 min" (same abbreviations in both languages). */
    fun duration(ms: Long): String {
        val totalMin = (ms / 60_000).coerceAtLeast(0)
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0L -> "$m min"
            m == 0L -> "$h h"
            else -> "$h h $m min"
        }
    }

    val fever: String get() = celsius(DoctorReport.FEVER_C)
}

/** Page size in PostScript points (1/72 in). */
enum class PageSize(val width: Int, val height: Int) {
    A4(595, 842), LETTER(612, 792);

    companion object {
        /** Letter where it is the norm (Mexico, US, Canada); A4 everywhere else. */
        fun forRegion(country: String): PageSize = if (country.uppercase() in setOf("US", "MX", "CA")) LETTER else A4
    }
}

/** A layout-free description of the document; the platform's PDF writer (Android: PdfWriter) measures and paginates it. */
sealed interface DocEl {
    data class Title(val text: String) : DocEl
    data class Heading(val text: String) : DocEl
    data class Para(val text: String, val small: Boolean = false, val bold: Boolean = false, val large: Boolean = false) : DocEl
    /** [weights] per column; [numeric] columns are centred. */
    data class Table(val weights: List<Float>, val header: List<String>, val rows: List<List<String>>, val numeric: Set<Int> = emptySet()) : DocEl
    /** Ruled lines to write an answer on. */
    data class Lines(val count: Int) : DocEl
    data class Gap(val points: Float) : DocEl
}

internal fun buildDocument(m: DoctorReportModel, L: ReportLocale, patientName: String?): List<DocEl> = buildList {
    add(DocEl.Title(L.s("report_doc_title")))
    patientName?.trim()?.takeIf { it.isNotEmpty() }?.let { add(DocEl.Para(L.s("report_doc_patient", it), bold = true)) }
    add(DocEl.Para(L.s("report_doc_range", L.date(m.from), L.date(m.to))))
    add(DocEl.Para(L.s("report_doc_generated", L.dateTime(m.generatedAtMs), m.zoneId), small = true))
    add(DocEl.Para(L.s("report_disclaimer"), small = true))
    add(DocEl.Gap(6f))

    if (m.isEmpty) {
        add(DocEl.Para(L.s("report_doc_nothing")))
        return@buildList
    }

    // 1. Medicines
    if (m.medications.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_meds")))
        add(DocEl.Table(
            weights = listOf(3f, 2.2f, 2.6f, 2.6f),
            header = listOf("report_col_medicine", "report_col_amount", "report_col_schedule", "report_col_course").map { L.s(it) },
            rows = m.medications.map { med ->
                listOf(
                    listOf(med.name, med.strength).filter { it.isNotBlank() }.joinToString(" ") +
                        (med.instructions.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""),
                    amountText(med, L),
                    scheduleText(med.schedule, L),
                    courseText(med, L),
                )
            },
        ))
    }

    // 2. Adherence (scheduled only)
    val scheduled = m.medications.filter { it.counts != null }
    if (scheduled.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_adherence")))
        add(DocEl.Table(
            weights = listOf(3f, 1.2f, 1.2f, 1.2f, 1.2f, 1.2f, 1.3f),
            header = listOf(
                "report_col_medicine", "report_col_due", "report_col_on_time", "report_col_late",
                "report_col_skipped", "report_col_unsure", "report_col_not_logged",
            ).map { L.s(it) },
            rows = scheduled.map { med ->
                val c = med.counts!!
                listOf(med.name, c.due, c.onTime, c.late, c.skipped, c.unknown, c.notLogged).map { it.toString() }
            },
            numeric = (1..6).toSet(),
        ))
        add(DocEl.Para(L.s("report_counts_note", DoctorReport.LATE_AFTER_MS / 60_000), small = true))
    }

    // 3. Exceptions
    if (m.exceptions.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_exceptions")))
        val withNotes = m.exceptions.any { it.note != null }
        add(DocEl.Table(
            weights = if (withNotes) listOf(2.2f, 2.6f, 1.8f, 1.6f, 1.4f, 2.4f) else listOf(2.2f, 3f, 2f, 1.8f, 1.6f),
            header = (listOf("report_col_planned", "report_col_medicine", "report_col_what", "report_col_actual", "report_col_delay") +
                if (withNotes) listOf("report_col_note") else emptyList()).map { L.s(it) },
            rows = m.exceptions.map { e ->
                listOf(
                    L.dateTime(e.plannedAt),
                    listOf(e.medName, e.strength).filter { it.isNotBlank() }.joinToString(" "),
                    L.s(when (e.kind) {
                        ExceptionKind.LATE -> "report_kind_late"
                        ExceptionKind.SKIPPED -> "report_kind_skipped"
                        ExceptionKind.UNKNOWN -> "report_kind_unknown"
                        ExceptionKind.NOT_LOGGED -> "report_kind_not_logged"
                    }),
                    e.actualAt?.let { if (L.date(it) == L.date(e.plannedAt)) L.time(it) else L.dateTime(it) } ?: "—",
                    e.delayMs?.let { "+" + L.duration(it) } ?: "—",
                ) + if (withNotes) listOf(e.note ?: "") else emptyList()
            },
        ))
        if (m.exceptionsMore > 0) add(DocEl.Para(L.s("report_more", m.exceptionsMore), small = true))
    }

    // 4. As needed
    if (m.asNeeded.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_prn")))
        m.asNeeded.forEach { p ->
            add(DocEl.Para(listOf(p.name, p.strength).filter { it.isNotBlank() }.joinToString(" "), bold = true))
            prnRules(p.minIntervalMinutes, p.maxPerDay, L)?.let { add(DocEl.Para(L.s("report_prn_rules", it), small = true)) }
            if (p.total == 0) {
                add(DocEl.Para(L.s("report_prn_none")))
                return@forEach
            }
            add(DocEl.Para(L.s("report_prn_summary", p.total, p.daysUsed, p.maxIn24h)))
            add(DocEl.Para(L.s("report_prn_per_day", p.perDay.joinToString(" · ") { "${L.date(it.date)}: ${it.count}" }), small = true))
            add(DocEl.Para(L.s("report_prn_doses", p.doses.joinToString(" · ") { d ->
                L.dateTime(d.at) + " " + L.amount(d.amount, d.unit) + (d.note?.let { " ($it)" } ?: "")
            }), small = true))
            p.overrides.forEach { o ->
                if (o.tooSoon) add(DocEl.Para(L.s("report_prn_override_soon", L.dateTime(o.at), L.duration(o.gapMs!!), L.duration(o.minIntervalMinutes!! * 60_000L))))
                if (o.overMax) add(DocEl.Para(L.s("report_prn_override_max", L.dateTime(o.at), o.countIn24h!!, o.maxPerDay!!)))
            }
        }
        if (m.asNeeded.any { it.overrides.isNotEmpty() }) add(DocEl.Para(L.s("report_prn_footnote"), small = true))
    }

    // 5. Temperature
    m.temperature?.let { t ->
        add(DocEl.Heading(L.s("report_sec_temp")))
        add(DocEl.Para(L.s("report_temp_summary", t.readings.size, L.temp(t.min), L.temp(t.max))))
        add(DocEl.Table(
            weights = listOf(2f, 2.6f, 2.6f, 1.4f),
            header = listOf("report_col_date", "report_col_lowest", "report_col_highest", "report_col_readings").map { L.s(it) },
            rows = t.days.map { d ->
                listOf(L.date(d.date), L.temp(d.min) + " · " + L.time(d.min.at), L.temp(d.max) + " · " + L.time(d.max.at), d.readings.toString())
            },
            numeric = setOf(3),
        ))
        add(DocEl.Para(L.s("report_fever_title", L.fever), bold = true))
        if (t.episodes.isEmpty()) add(DocEl.Para(L.s("report_fever_none", L.fever)))
        t.episodes.forEach { e ->
            val span = if (e.start == e.lastFeverAt) L.dateTime(e.start) else L.dateTime(e.start) + " – " + L.dateTime(e.lastFeverAt)
            val end = e.endedAt?.let { L.s("report_fever_ended", L.dateTime(it)) } ?: L.s("report_fever_ongoing")
            add(DocEl.Para("• " + L.s("report_fever_line", span, L.temp(e.peak), e.readings, e.afterAntipyretic, end)))
        }
        t.lastFeverAt?.let { add(DocEl.Para(L.s("report_fever_last", L.fever, L.dateTime(it)))) }
        add(DocEl.Para(L.s("report_temp_note", (DoctorReport.FEVER_JOIN_GAP_MS / 3_600_000).toInt()), small = true))
    }

    // 6. BP / pulse / SpO2
    m.otherVitals?.let { o ->
        add(DocEl.Heading(L.s("report_sec_vitals")))
        if (o.truncated) {
            add(DocEl.Para(L.s("report_vitals_truncated", o.total)))
            add(DocEl.Para(L.s("report_vitals_stats", stat(o.systolic), stat(o.diastolic), stat(o.pulse), stat(o.spo2)), small = true))
        }
        add(DocEl.Table(
            weights = listOf(2.6f, 2f, 1.2f, 1.2f),
            header = listOf("report_col_time", "report_col_bp", "report_col_pulse", "report_col_spo2").map { L.s(it) },
            rows = o.rows.map { r ->
                val bp = if (r.systolic != null || r.diastolic != null) {
                    "${r.systolic ?: "?"}/${r.diastolic ?: "?"}" + when (r.bpMark) { Mark.HIGH -> " ▲"; Mark.LOW -> " ▼"; null -> "" }
                } else "—"
                listOf(L.dateTime(r.at), bp, r.pulse?.toString() ?: "—", r.spo2?.let { "$it %" + if (r.spo2Low) " ▼" else "" } ?: "—")
            },
            numeric = setOf(1, 2, 3),
        ))
        add(DocEl.Para(L.s("report_vitals_legend", DoctorReport.BP_HIGH_SYSTOLIC, DoctorReport.BP_HIGH_DIASTOLIC,
            DoctorReport.BP_LOW_SYSTOLIC, DoctorReport.BP_LOW_DIASTOLIC, DoctorReport.SPO2_LOW), small = true))
    }

    // 7. Questions
    if (m.openQuestions.isNotEmpty() || m.answeredQuestions.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_questions")))
        m.openQuestions.forEachIndexed { i, q ->
            add(DocEl.Para("${i + 1}. ${q.text}", large = true))
            add(DocEl.Lines(2))
        }
        if (m.answeredQuestions.isNotEmpty()) {
            add(DocEl.Para(L.s("report_sec_answered"), bold = true))
            m.answeredQuestions.forEach { q ->
                add(DocEl.Para("• ${q.text}" + (q.answer.takeIf { it.isNotBlank() }?.let { "\n  " + L.s("report_answer", it) } ?: "")))
            }
        }
    }

    // 8. Care plan
    if (m.carePlan.isNotEmpty() || m.appointments.isNotEmpty()) {
        add(DocEl.Heading(L.s("report_sec_care")))
        m.carePlan.forEach { i ->
            val dates = listOfNotNull(i.startDate?.let(L::date), i.endDate?.let(L::date)).joinToString(" – ")
            add(DocEl.Para("• " + i.text + if (dates.isNotEmpty()) " ($dates)" else ""))
        }
        if (m.appointments.isNotEmpty()) {
            add(DocEl.Para(L.s("report_sec_appts"), bold = true))
            m.appointments.forEach { a ->
                val line = listOfNotNull(L.date(a.date) + (a.time?.let { " " + it.take(5) } ?: ""), a.title, a.location.takeIf { it.isNotBlank() })
                add(DocEl.Para("• " + line.joinToString(" · ")))
            }
        }
    }
}

private fun stat(s: Stat?): String = s?.let { "${it.min} / ${it.median} / ${it.max}" } ?: "—"

private fun amountText(med: MedReport, L: ReportLocale): String =
    med.amounts.mapIndexed { i, a ->
        val v = L.amount(a.amount, a.unit)
        if (i == 0 || a.fromMs == null) v else L.s("report_amount_from", v, L.date(a.fromMs!!))
    }.joinToString(" →\n")

private fun prnRules(minInterval: Int?, maxPerDay: Int?, L: ReportLocale): String? = listOfNotNull(
    minInterval?.let { L.s("report_sched_prn_min", L.duration(it * 60_000L)) },
    maxPerDay?.let { L.s("report_sched_prn_max", it) },
).joinToString(", ").ifEmpty { null }

private fun scheduleText(s: ScheduleSummary, L: ReportLocale): String = when (s) {
    is ScheduleSummary.Interval ->
        if (s.everyMinutes % 60 == 0) L.s("report_sched_every_h", s.everyMinutes / 60) else L.s("report_sched_every_min", s.everyMinutes)
    is ScheduleSummary.Times -> L.s("report_sched_times", s.times.joinToString(" · ") { pad2(it.hour) + ":" + pad2(it.minute) })
    is ScheduleSummary.AsNeeded -> listOfNotNull(L.s("report_sched_prn"), prnRules(s.minIntervalMinutes, s.maxPerDay, L)).joinToString(", ")
    ScheduleSummary.Unknown -> "—"
}

private fun courseText(med: MedReport, L: ReportLocale): String {
    val dates = if (med.firstDoseDate != null && med.lastDoseDate != null && med.schedule !is ScheduleSummary.AsNeeded)
        L.s("report_course_dates", L.date(med.firstDoseDate!!), L.date(med.lastDoseDate!!)) else null
    val status = when (med.status) {
        CourseStatus.ACTIVE -> L.s("report_status_active")
        CourseStatus.COMPLETED -> L.s("report_status_completed")
        CourseStatus.STOPPED -> L.s("report_status_stopped", med.stoppedAt?.let(L::date) ?: "?")
        CourseStatus.REMOVED -> L.s("report_status_removed")
    }
    return listOfNotNull(dates, status).joinToString("\n")
}

/** Short plain-text summary for messaging apps (target < 1500 characters). */
internal fun buildTextSummary(m: DoctorReportModel, L: ReportLocale, patientName: String?): String = buildString {
    appendLine(L.s("report_text_header", L.date(m.from), L.date(m.to)))
    patientName?.trim()?.takeIf { it.isNotEmpty() }?.let { appendLine(L.s("report_doc_patient", it)) }
    if (m.isEmpty) {
        appendLine(L.s("report_doc_nothing"))
    }
    m.medications.forEach { med ->
        val c = med.counts ?: return@forEach
        appendLine(L.s("report_text_med", med.name, c.due, c.onTime, c.late, c.skipped, c.unknown, c.notLogged))
    }
    m.asNeeded.filter { it.total > 0 }.forEach { p ->
        appendLine(L.s("report_text_prn", p.name, p.total, p.daysUsed, p.overrides.size))
    }
    m.temperature?.let { t ->
        if (t.episodes.isEmpty()) appendLine(L.s("report_text_no_fever", L.fever, L.temp(t.max)))
        else appendLine(L.s("report_text_fever", L.fever, t.episodes.size, L.temp(t.max)))
    }
    m.otherVitals?.let { o ->
        if (o.bpReadings > 0) appendLine(L.s("report_text_bp", o.bpReadings, o.bpHigh, o.bpLow))
    }
    if (m.openQuestions.isNotEmpty()) {
        appendLine()
        appendLine(L.s("report_sec_questions") + ":")
        var shown = 0
        for ((i, q) in m.openQuestions.withIndex()) {
            val line = "${i + 1}. ${q.text}"
            if (length + line.length > 1300) break
            appendLine(line)
            shown++
        }
        if (shown < m.openQuestions.size) appendLine((m.openQuestions.size - shown).let { n -> L.q("report_text_more_questions", n, n) })
    }
    appendLine()
    append(L.s("report_disclaimer"))
}
