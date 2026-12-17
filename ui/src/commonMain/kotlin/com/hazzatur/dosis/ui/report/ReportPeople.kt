package com.hazzatur.dosis.ui.report

import com.hazzatur.dosis.shared.report.ReportInput

/** Pure per-person helpers of the report dialog (plan v0.7 §6). */
internal object ReportPeople {
    /** Every person id that owns a row of [input] (medications, readings, questions/instructions, appointments). */
    fun owners(input: ReportInput): Set<String> = buildSet {
        input.medications.forEach { add(it.personId) }
        input.vitals.forEach { add(it.personId) }
        input.instructions.forEach { add(it.personId) }
        input.appointments.forEach { add(it.personId) }
    }

    /** The report header's patient line: what the user typed, else [personName] (2+ people); null = no line (v0.6). */
    fun header(typed: String, personName: String?): String? =
        typed.trim().ifEmpty { personName?.trim().orEmpty() }.ifEmpty { null }

    /**
     * The live entries no report includes because their person isn't known here (`report_unassigned`), for the
     * "Whose is this?" list: medicine names, reading times, question / instruction texts, appointment titles. Shown in
     * the app only; never logged.
     */
    fun unassignedLines(input: ReportInput, known: Set<String>, dateTime: (Long) -> String): List<String> = buildList {
        input.medications.filter { !it.deleted && it.personId !in known }
            .forEach { add(listOf(it.name, it.strength).filter(String::isNotBlank).joinToString(" ")) }
        input.vitals.filter { !it.deleted && it.personId !in known }.sortedBy { it.takenAt }.forEach { add(dateTime(it.takenAt)) }
        input.instructions.filter { !it.deleted && it.personId !in known }.forEach { add(it.text.trim()) }
        input.appointments.filter { !it.deleted && it.personId !in known }.forEach { add(it.title.trim() + " · " + it.date) }
    }
}
