package com.hazzatur.dosis.ui.report

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.report.DoctorReport
import com.hazzatur.dosis.shared.report.ReportInput
import com.hazzatur.dosis.shared.report.forPerson
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.ui.settings.CsvKind
import com.hazzatur.dosis.ui.settings.personCsv
import com.hazzatur.dosis.ui.text.isoMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * v0.7 golden files for a two-person household (resources/report-golden/two-*.{en,es}.txt): Persona Uno has the full
 * v0.6 fixture, Persona Dos a short course of her own on the same days. Each report names its person and holds only
 * that person's data; the CSVs carry the `person` column (the name). Regenerate after a deliberate change with
 * `DOSIS_UPDATE_GOLDEN=<absolute path of ui/src/jvmTest/resources/report-golden>` in the environment.
 */
class ReportTwoPeopleGoldenTest {
    private val zone = ReportFixture.zone
    private val uno = PersonEntity(id = PersonEntity.DEFAULT_ID, name = "Persona Uno", label = "Uno", updatedAt = 1, updatedBy = "t")
    private val dos = PersonEntity(id = "person-dos", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 1, updatedBy = "t")
    private val people = listOf(uno, dos)

    private fun spec(rule: ScheduleRule) =
        DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), ScheduleSpec(rule, EndCondition.Never, zone.id))

    /** Persona Dos: Placebina 20 mg at 09:00 since Dec 10 (one skipped, one not logged), two readings, a question, a visit. */
    private fun household(): Backup {
        val u = ReportFixture.full()
        val med = MedicationEntity(
            id = "dos-1", name = "Placebina", strength = "20 mg", scheduleJson = spec(ScheduleRule.TimesOfDay(LocalDate(2026, 12, 10), listOf(LocalTime(9, 0)))),
            createdAt = 0, updatedAt = 1, updatedBy = "t", personId = dos.id,
        )
        val doses = (10..14).map { d ->
            val p = ReportFixture.ms(d, 9)
            val status = when (d) { 11 -> DoseStatus.SKIPPED; 13 -> DoseStatus.PLANNED; else -> DoseStatus.TAKEN }
            DoseEntity(
                id = DoseEntity.idFor(med.id, p), medicationId = med.id, plannedAt = p, status = status,
                actualAt = if (status == DoseStatus.PLANNED) null else p + 20 * 60_000L, updatedAt = 1, updatedBy = "t",
                amount = if (status == DoseStatus.PLANNED) null else 1.0, amountUnit = if (status == DoseStatus.PLANNED) null else "tablet",
            )
        }
        val vitals = listOf(
            VitalEntity(id = "dos-v1", takenAt = ReportFixture.ms(11, 7), temperatureC = 39.2, temperatureEntered = 39.2, temperatureUnit = "C", updatedAt = 1, updatedBy = "t", personId = dos.id),
            VitalEntity(id = "dos-v2", takenAt = ReportFixture.ms(12, 7), systolic = 132, diastolic = 84, pulse = 90, updatedAt = 1, updatedBy = "t", personId = dos.id),
        )
        val question = InstructionEntity(id = "dos-q1", kind = InstructionKind.QUESTION, text = "Placebina with coffee?", updatedAt = 1, updatedBy = "t", personId = dos.id)
        val visit = AppointmentEntity(id = "dos-a1", title = "Dentist", date = "2026-12-20", time = "16:00:00", updatedAt = 1, updatedBy = "t", personId = dos.id)
        return Backup(
            exportedAt = ReportFixture.now, prescriptions = emptyList(),
            medications = u.medications + med, doses = u.doses + doses, vitals = u.vitals + vitals,
            instructions = u.instructions + question, appointments = u.appointments + visit,
            version = Backup.CURRENT, people = people,
        )
    }

    private fun render(b: Backup, person: PersonEntity, lang: ReportLanguage): String {
        val all = ReportInput(b.medications, b.doses, b.vitals, b.instructions, b.appointments)
        val scoped = all.forPerson(person.id)
        val m = DoctorReport.build(scoped, ReportFixture.from, ReportFixture.to, zone, ReportFixture.now, includeNotes = true)
        val name = PersonChoice.name(person.id, people) { "Person $it" }
        val header = ReportPeople.header("", name)
        val L = ReportLocale(lang, zone)
        val iso = { ms: Long -> isoMinute(ms, zone) }
        return buildString {
            appendLine("=== text")
            appendLine(buildTextSummary(m, L, header))
            appendLine("=== doc")
            buildDocument(m, L, header).forEach { appendLine(it.toString()) }
            appendLine("=== report csv")
            appendLine(buildDosesCsv(scoped, m, zone, name))
            appendLine("=== doses csv")
            appendLine(personCsv(CsvKind.DOSES, b, person.id, name, ReportFixture.now, iso).first)
            appendLine("=== vitals csv")
            append(personCsv(CsvKind.VITALS, b, person.id, name, ReportFixture.now, iso).first)
        }
    }

    @Test fun eachPersonsReportMatchesItsGolden() {
        val update = System.getenv("DOSIS_UPDATE_GOLDEN")
        val b = household()
        var n = 0
        for (p in people) for (lang in ReportLanguage.entries) {
            val name = "two-${p.label.lowercase()}.${lang.name.lowercase()}.txt"
            val actual = render(b, p, lang)
            n++
            if (update != null) { File(update, name).writeText(actual); continue }
            val golden = javaClass.getResourceAsStream("/report-golden/$name")?.use { it.readBytes().decodeToString() }
                ?: error("missing golden $name")
            assertEquals(golden, actual, name)
        }
        assertEquals(4, n)
    }
}
