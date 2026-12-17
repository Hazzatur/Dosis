package com.hazzatur.dosis.shared.report

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * Every word of the doctor report (PDF body, footer, plain-text summary) in both report languages, plus the
 * report's fixed date patterns. The report language is chosen separately from the app language, and Compose
 * resources can only load the UI's language: so the words live here, as plain Kotlin, not as resources.
 *
 * Generated once (v0.5) from v0.4's androidApp `strings_report.xml` (document part, aapt escapes resolved) and
 * hand-owned since: edit HERE. ReportTextTest keeps en/es keys, placeholders and plural forms in step.
 * Templates use Android/Java placeholders (`%1$s`, `%1$d`, `%%`); [s] with no arguments returns the template as is
 * (as Resources.getString(id) did).
 */
object ReportText {
    const val EN = "en"
    const val ES = "es"

    /** "es", "es-MX", "es_MX" → Spanish; anything else → English. */
    fun lang(tag: String): String = if (tag.lowercase().startsWith("es")) ES else EN

    /** A report string in [lang], formatted with [args]. Throws on an unknown key (a programming error). */
    fun s(lang: String, key: String, vararg args: Any): String {
        val t = strings(lang)[key] ?: throw IllegalArgumentException("no report string $key")
        return if (args.isEmpty()) t else format(t, args)
    }

    /** A plural in [lang] chosen by [n] (CLDR rules, see [pluralCategory]), formatted with [args]. */
    fun q(lang: String, key: String, n: Int, vararg args: Any): String {
        val forms = plurals(lang)[key] ?: throw IllegalArgumentException("no report plural $key")
        val t = forms[pluralCategory(lang, n)] ?: forms.getValue("other")
        return format(t, args)
    }

    /**
     * CLDR cardinal categories for integers. en: one (1), other. es: one (1), many (non-zero multiples of
     * 1 000 000), other. Spanish "many" uses the "other" text.
     */
    fun pluralCategory(lang: String, n: Int): String = when {
        n == 1 -> "one"
        lang(lang) == ES && n != 0 && n % 1_000_000 == 0 -> "many"
        else -> "other"
    }

    /** Every key → text, per language (tests). */
    fun strings(lang: String): Map<String, String> = if (lang(lang) == ES) ES_STRINGS else EN_STRINGS

    /** Every plural key → category → text, per language (tests). */
    fun plurals(lang: String): Map<String, Map<String, String>> = if (lang(lang) == ES) ES_PLURALS else EN_PLURALS

    /** "Dec 14, 2026" (en) / "14/12/2026" (es): v0.4's "MMM d, yyyy" / "dd/MM/yyyy". */
    fun date(lang: String, d: LocalDate): String =
        if (lang(lang) == ES) pad2(d.day) + "/" + pad2(d.month.ordinal + 1) + "/" + year(d.year)
        else EN_MONTHS[d.month.ordinal] + " " + d.day + ", " + year(d.year)

    /** "09:05": always 24 h (normal in clinical documents, whatever the phone's setting). */
    fun time(t: LocalDateTime): String = pad2(t.hour) + ":" + pad2(t.minute)

    /** English short month names (CLDR "MMM" in en, as java.time and Android format them). */
    private val EN_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun pad2(n: Int): String = if (n in 0..9) "0$n" else n.toString()

    /** "yyyy": at least 4 digits. */
    private fun year(y: Int): String = if (y in 0..999) y.toString().padStart(4, '0') else y.toString()

    /**
     * java.util.Formatter's subset the report uses: `%N$s`, `%N$d`, unnumbered `%s` / `%d` (in order) and `%%`.
     * Numbers are written with ASCII digits and no grouping (what Formatter does in en and es). Anything else is kept.
     */
    fun format(template: String, args: Array<out Any>): String {
        val out = StringBuilder(template.length + 16)
        var next = 0
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (c != '%' || i + 1 >= template.length) { out.append(c); i++; continue }
            if (template[i + 1] == '%') { out.append('%'); i += 2; continue }
            var j = i + 1
            while (j < template.length && template[j].isDigit()) j++
            val numbered = j > i + 1 && j < template.length && template[j] == '$'
            val convAt = if (numbered) j + 1 else i + 1
            val conv = template.getOrNull(convAt)
            if (conv != 's' && conv != 'd' || (!numbered && j != i + 1)) { out.append(c); i++; continue }
            val index = if (numbered) template.substring(i + 1, j).toInt() - 1 else next++
            out.append(args.getOrNull(index)?.toString() ?: "null")
            i = convAt + 1
        }
        return out.toString()
    }

    // ---- Generated from v0.4 strings_report.xml; hand-owned from v0.5 on. ----

    private val EN_STRINGS: Map<String, String> = mapOf(
        "report_doc_title" to "Dosis: medication and symptom summary",
        "report_doc_patient" to "Patient: %1\$s",
        "report_doc_range" to "Dates: %1\$s to %2\$s",
        "report_doc_generated" to "Created %1\$s (time zone %2\$s)",
        "report_disclaimer" to "Recorded by the patient in the Dosis app; not verified by a clinician.",
        "report_doc_nothing" to "Nothing was recorded in these dates.",
        "report_sec_meds" to "Medicines",
        "report_sec_adherence" to "Scheduled doses",
        "report_sec_exceptions" to "Late, skipped and unlogged doses",
        "report_sec_prn" to "As-needed medicines",
        "report_sec_temp" to "Temperature",
        "report_sec_vitals" to "Blood pressure, pulse and oxygen",
        "report_sec_questions" to "Questions for the doctor",
        "report_sec_answered" to "Already answered",
        "report_sec_care" to "Care plan",
        "report_sec_appts" to "Appointments",
        "report_col_medicine" to "Medicine",
        "report_col_amount" to "Amount",
        "report_col_schedule" to "Schedule",
        "report_col_course" to "Course",
        "report_col_due" to "Due",
        "report_col_on_time" to "On time",
        "report_col_late" to "Late",
        "report_col_skipped" to "Skipped",
        "report_col_unsure" to "Not sure",
        "report_col_not_logged" to "Not logged",
        "report_col_planned" to "Planned",
        "report_col_what" to "What happened",
        "report_col_actual" to "Taken at",
        "report_col_delay" to "Delay",
        "report_col_note" to "Note",
        "report_col_date" to "Date",
        "report_col_lowest" to "Lowest",
        "report_col_highest" to "Highest",
        "report_col_readings" to "Readings",
        "report_col_time" to "Time",
        "report_col_bp" to "BP (mmHg)",
        "report_col_pulse" to "Pulse",
        "report_col_spo2" to "SpO₂",
        "report_kind_late" to "Taken late",
        "report_kind_skipped" to "Skipped",
        "report_kind_unknown" to "Not sure",
        "report_kind_not_logged" to "Not logged",
        "report_status_active" to "active",
        "report_status_completed" to "completed",
        "report_status_stopped" to "stopped on %1\$s",
        "report_status_removed" to "removed from the app",
        "report_course_dates" to "%1\$s to %2\$s",
        "report_sched_every_h" to "every %1\$d h",
        "report_sched_every_min" to "every %1\$d min",
        "report_sched_times" to "daily at %1\$s",
        "report_sched_prn" to "as needed",
        "report_sched_prn_min" to "at least %1\$s apart",
        "report_sched_prn_max" to "max %1\$d in 24 h",
        "report_amount_from" to "%1\$s from %2\$s",
        "report_counts_note" to "On time = taken within %1\$d min of the planned time. Only doses planned up to the time of this report are counted. These are counts as recorded by the patient, not scores.",
        "report_more" to "…and %1\$d more",
        "report_prn_summary" to "Doses: %1\$d · days used: %2\$d · most in any 24 h: %3\$d",
        "report_prn_rules" to "Rules: %1\$s",
        "report_prn_none" to "Not used in these dates.",
        "report_prn_per_day" to "Per day: %1\$s",
        "report_prn_doses" to "Doses: %1\$s",
        "report_prn_override_soon" to "! %1\$s: %2\$s after the previous dose (minimum %3\$s)",
        "report_prn_override_max" to "! %1\$s: %2\$d in 24 h (maximum %3\$d)",
        "report_prn_footnote" to "Lines marked ! were worked out from the recorded times. They include doses the patient logged despite a warning.",
        "report_temp_summary" to "Readings: %1\$d · lowest %2\$s · highest %3\$s",
        "report_fever_title" to "Fever episodes (≥ %1\$s)",
        "report_fever_none" to "No reading at or above %1\$s.",
        "report_fever_line" to "%1\$s: peak %2\$s, readings above the threshold: %3\$d, after a fever reducer: %4\$d; %5\$s",
        "report_fever_ended" to "first lower reading %1\$s",
        "report_fever_ongoing" to "no lower reading yet",
        "report_fever_last" to "Last reading at or above %1\$s: %2\$s",
        "report_temp_note" to "Temperatures are shown in °C; readings typed in °F are also shown as typed, in brackets. Readings less than %1\$d h apart belong to the same episode.",
        "report_vitals_truncated" to "Readings: %1\$d. Listed: the 5 highest and 5 lowest blood pressures (and any low SpO₂).",
        "report_vitals_stats" to "Systolic %1\$s · diastolic %2\$s · pulse %3\$s · SpO₂ %4\$s (lowest / median / highest)",
        "report_vitals_legend" to "▲ blood pressure at or above %1\$d/%2\$d mmHg · ▼ below %3\$d/%4\$d mmHg · SpO₂ ▼ below %5\$d%%. Simple reference marks only, not a diagnosis.",
        "report_answer" to "Answer: %1\$s",
        "report_footer" to "Generated by Dosis on %1\$s. Not medical advice.",
        "report_page" to "Page %1\$d of %2\$d",
        "report_text_header" to "Dosis summary, %1\$s to %2\$s",
        "report_text_med" to "%1\$s: due %2\$d · on time %3\$d · late %4\$d · skipped %5\$d · not sure %6\$d · not logged %7\$d",
        "report_text_prn" to "%1\$s (as needed): doses %2\$d, days used %3\$d, outside the rules %4\$d",
        "report_text_fever" to "Fever ≥ %1\$s: episodes %2\$d · highest %3\$s",
        "report_text_no_fever" to "No fever ≥ %1\$s recorded (highest %2\$s).",
        "report_text_bp" to "Blood pressure: readings %1\$d · ▲ %2\$d · ▼ %3\$d",
    )

    private val EN_PLURALS: Map<String, Map<String, String>> = mapOf(
        "report_text_more_questions" to mapOf("one" to "(%1\$d more question in the PDF)", "other" to "(%1\$d more questions in the PDF)"),
    )

    private val ES_STRINGS: Map<String, String> = mapOf(
        "report_doc_title" to "Dosis: resumen de medicamentos y síntomas",
        "report_doc_patient" to "Paciente: %1\$s",
        "report_doc_range" to "Fechas: %1\$s al %2\$s",
        "report_doc_generated" to "Creado el %1\$s (zona horaria %2\$s)",
        "report_disclaimer" to "Registrado por el paciente en la app Dosis; no verificado por personal médico.",
        "report_doc_nothing" to "No hay nada registrado en estas fechas.",
        "report_sec_meds" to "Medicamentos",
        "report_sec_adherence" to "Dosis programadas",
        "report_sec_exceptions" to "Dosis tarde, omitidas o sin registrar",
        "report_sec_prn" to "Medicamentos según necesidad",
        "report_sec_temp" to "Temperatura",
        "report_sec_vitals" to "Presión arterial, pulso y oxigenación",
        "report_sec_questions" to "Preguntas para el médico",
        "report_sec_answered" to "Ya respondidas",
        "report_sec_care" to "Indicaciones",
        "report_sec_appts" to "Citas",
        "report_col_medicine" to "Medicamento",
        "report_col_amount" to "Cantidad",
        "report_col_schedule" to "Horario",
        "report_col_course" to "Tratamiento",
        "report_col_due" to "Programadas",
        "report_col_on_time" to "A tiempo",
        "report_col_late" to "Tarde",
        "report_col_skipped" to "Omitida",
        "report_col_unsure" to "Sin certeza",
        "report_col_not_logged" to "Sin registrar",
        "report_col_planned" to "Programada",
        "report_col_what" to "Qué pasó",
        "report_col_actual" to "Tomada a las",
        "report_col_delay" to "Retraso",
        "report_col_note" to "Nota",
        "report_col_date" to "Fecha",
        "report_col_lowest" to "Mínima",
        "report_col_highest" to "Máxima",
        "report_col_readings" to "Mediciones",
        "report_col_time" to "Hora",
        "report_col_bp" to "PA (mmHg)",
        "report_col_pulse" to "Pulso",
        "report_col_spo2" to "SpO₂",
        "report_kind_late" to "Tomada tarde",
        "report_kind_skipped" to "Omitida",
        "report_kind_unknown" to "Sin certeza",
        "report_kind_not_logged" to "Sin registrar",
        "report_status_active" to "en curso",
        "report_status_completed" to "terminado",
        "report_status_stopped" to "suspendido el %1\$s",
        "report_status_removed" to "eliminado de la app",
        "report_course_dates" to "%1\$s al %2\$s",
        "report_sched_every_h" to "cada %1\$d h",
        "report_sched_every_min" to "cada %1\$d min",
        "report_sched_times" to "diario: %1\$s",
        "report_sched_prn" to "según necesidad",
        "report_sched_prn_min" to "con al menos %1\$s entre dosis",
        "report_sched_prn_max" to "máximo %1\$d en 24 h",
        "report_amount_from" to "%1\$s desde el %2\$s",
        "report_counts_note" to "A tiempo = tomada dentro de los %1\$d min siguientes a la hora programada. Solo se cuentan las dosis programadas hasta la hora de este reporte. Son conteos registrados por el paciente, no calificaciones.",
        "report_more" to "…y %1\$d más",
        "report_prn_summary" to "Dosis: %1\$d · días con uso: %2\$d · máximo en 24 h: %3\$d",
        "report_prn_rules" to "Reglas: %1\$s",
        "report_prn_none" to "No se usó en estas fechas.",
        "report_prn_per_day" to "Por día: %1\$s",
        "report_prn_doses" to "Dosis: %1\$s",
        "report_prn_override_soon" to "! %1\$s: %2\$s después de la dosis anterior (mínimo %3\$s)",
        "report_prn_override_max" to "! %1\$s: %2\$d en 24 h (máximo %3\$d)",
        "report_prn_footnote" to "Las líneas marcadas con ! se calcularon a partir de las horas registradas. Incluyen dosis que el paciente registró a pesar de una advertencia.",
        "report_temp_summary" to "Mediciones: %1\$d · mínima %2\$s · máxima %3\$s",
        "report_fever_title" to "Episodios de fiebre (≥ %1\$s)",
        "report_fever_none" to "Ninguna medición igual o mayor a %1\$s.",
        "report_fever_line" to "%1\$s: máxima %2\$s, mediciones sobre el umbral: %3\$d, después de un antipirético: %4\$d; %5\$s",
        "report_fever_ended" to "primera medición más baja %1\$s",
        "report_fever_ongoing" to "aún sin una medición más baja",
        "report_fever_last" to "Última medición igual o mayor a %1\$s: %2\$s",
        "report_temp_note" to "Las temperaturas se muestran en °C; las que se escribieron en °F también aparecen como se escribieron, entre paréntesis. Las mediciones con menos de %1\$d h de diferencia forman un mismo episodio.",
        "report_vitals_truncated" to "Mediciones: %1\$d. Se listan las 5 presiones más altas y las 5 más bajas (y cualquier SpO₂ baja).",
        "report_vitals_stats" to "Sistólica %1\$s · diastólica %2\$s · pulso %3\$s · SpO₂ %4\$s (mínima / mediana / máxima)",
        "report_vitals_legend" to "▲ presión igual o mayor a %1\$d/%2\$d mmHg · ▼ menor a %3\$d/%4\$d mmHg · SpO₂ ▼ menor a %5\$d%%. Solo son marcas de referencia, no un diagnóstico.",
        "report_answer" to "Respuesta: %1\$s",
        "report_footer" to "Generado por Dosis el %1\$s. No es consejo médico.",
        "report_page" to "Página %1\$d de %2\$d",
        "report_text_header" to "Resumen de Dosis, %1\$s al %2\$s",
        "report_text_med" to "%1\$s: programadas %2\$d · a tiempo %3\$d · tarde %4\$d · omitidas %5\$d · sin certeza %6\$d · sin registrar %7\$d",
        "report_text_prn" to "%1\$s (según necesidad): dosis %2\$d, días con uso %3\$d, fuera de las reglas %4\$d",
        "report_text_fever" to "Fiebre ≥ %1\$s: episodios %2\$d · máxima %3\$s",
        "report_text_no_fever" to "Sin fiebre ≥ %1\$s registrada (máxima %2\$s).",
        "report_text_bp" to "Presión arterial: mediciones %1\$d · ▲ %2\$d · ▼ %3\$d",
    )

    private val ES_PLURALS: Map<String, Map<String, String>> = mapOf(
        "report_text_more_questions" to mapOf("one" to "(%1\$d pregunta más en el PDF)", "many" to "(%1\$d preguntas más en el PDF)", "other" to "(%1\$d preguntas más en el PDF)"),
    )
}
