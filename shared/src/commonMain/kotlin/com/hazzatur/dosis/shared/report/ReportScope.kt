package com.hazzatur.dosis.shared.report

/**
 * One person's report input (plan v0.7 §6, DECIDED 4: a report is for one person and never mixes two people's data).
 * Keeps only [personId]'s medications and the doses of those medications, and [personId]'s vitals, instructions
 * (questions included) and appointments; then checks that nothing else passed (an [IllegalStateException] here is a
 * bug, never a partial report).
 */
fun ReportInput.forPerson(personId: String): ReportInput {
    val meds = medications.filter { it.personId == personId }
    val medIds = meds.mapTo(HashSet()) { it.id }
    val scoped = ReportInput(
        medications = meds,
        doses = doses.filter { it.medicationId in medIds },
        vitals = vitals.filter { it.personId == personId },
        instructions = instructions.filter { it.personId == personId },
        appointments = appointments.filter { it.personId == personId },
    )
    ReportScope.check(scoped, personId)
    return scoped
}

object ReportScope {
    /** Throws if [input] holds anything that isn't [personId]'s. */
    fun check(input: ReportInput, personId: String) {
        val medIds = input.medications.mapTo(HashSet()) { it.id }
        check(input.medications.all { it.personId == personId }) { "report: medication of another person" }
        check(input.doses.all { it.medicationId in medIds }) { "report: dose of another person's medication" }
        check(input.vitals.all { it.personId == personId }) { "report: vital of another person" }
        check(input.instructions.all { it.personId == personId }) { "report: instruction of another person" }
        check(input.appointments.all { it.personId == personId }) { "report: appointment of another person" }
    }

    /**
     * Live entries whose person isn't one of [knownPeople] (deleted people count as known: they keep their name).
     * They are in no person's report; the report screen says so (`report_unassigned`, plural).
     */
    fun unassignedCount(input: ReportInput, knownPeople: Set<String>): Int =
        input.medications.count { !it.deleted && it.personId !in knownPeople } +
            input.vitals.count { !it.deleted && it.personId !in knownPeople } +
            input.instructions.count { !it.deleted && it.personId !in knownPeople } +
            input.appointments.count { !it.deleted && it.personId !in knownPeople }
}
