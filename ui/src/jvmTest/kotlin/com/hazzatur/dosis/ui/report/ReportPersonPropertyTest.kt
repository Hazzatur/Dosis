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
import com.hazzatur.dosis.shared.report.ReportScope
import com.hazzatur.dosis.shared.report.forPerson
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.ui.settings.CsvKind
import com.hazzatur.dosis.ui.settings.personCsv
import com.hazzatur.dosis.ui.text.isoMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * DECIDED 4 as a property (plan v0.7 §6/§10 U3): random data for three people (plus rows of a person this device doesn't
 * know) → the report text, the PDF document model and both CSVs made for ONE person never contain another person's
 * ids, names, medicine names, notes, questions, appointments or readings. Synthetic data only; failures name the
 * seed and the token's kind, never print the documents.
 */
class ReportPersonPropertyTest {
    private val zone = ReportFixture.zone
    private val now = ReportFixture.now
    private val from = LocalDate(2026, 12, 1)
    private val to = LocalDate(2026, 12, 14)
    private val numbered = { n: Int -> "Person $n" }

    private val people = listOf(
        PersonEntity(id = PersonEntity.DEFAULT_ID, name = "Persona Uno", label = "Uno", updatedAt = 1, updatedBy = "t"),
        PersonEntity(id = "person-p2", name = "Persona Dos", label = "Dos", sortOrder = 1, updatedAt = 1, updatedBy = "t"),
        PersonEntity(id = "person-p3", name = "Niño Prueba", label = "Niño", sortOrder = 2, updatedAt = 1, updatedBy = "t"),
    )
    /** Rows written by a device that knows a person this one doesn't ("?"): in nobody's report. */
    private val ghost = "person-ghost"
    private val owners = people.map { it.id } + ghost

    /** What one owner's rows put into documents. */
    private class Tokens {
        val ids = mutableListOf<String>()
        val words = mutableListOf<String>()
        /** Temperatures as the report writes them ("36.2 °C") and as the CSV writes them ("\"36.2\""). */
        val temps = mutableListOf<Double>()
        val systolic = mutableListOf<Int>()
        val bp = mutableListOf<String>()
    }

    private class Data(val backup: Backup, val tokens: Map<String, Tokens>, val ghostRows: Int)

    private fun ms(d: Int, h: Int, m: Int = 0) = LocalDateTime(2026, 12, d, h, m).toInstant(zone).toEpochMilliseconds()

    private fun spec(rule: ScheduleRule) =
        DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), ScheduleSpec(rule, EndCondition.Never, zone.id))

    /** "Med" + 7 capitals: never part of a fixed report word, and never a substring of another token. */
    private fun word(r: Random, prefix: String) = prefix + (1..7).map { 'A' + r.nextInt(26) }.joinToString("")

    private fun generate(seed: Int): Data {
        val r = Random(seed)
        val tokens = owners.associateWith { Tokens() }
        val meds = mutableListOf<MedicationEntity>()
        val doses = mutableListOf<DoseEntity>()
        val vitals = mutableListOf<VitalEntity>()
        val instructions = mutableListOf<InstructionEntity>()
        val appointments = mutableListOf<AppointmentEntity>()
        var ghostRows = 0
        owners.forEachIndexed { idx, owner ->
            val t = tokens.getValue(owner)
            repeat(1 + r.nextInt(3)) { k ->
                val id = "m$idx-$k-${r.nextInt(1_000_000)}"
                val name = word(r, "Med")
                val rule = when (r.nextInt(3)) {
                    0 -> ScheduleRule.Interval(LocalDateTime(2026, 12, 1 + r.nextInt(10), 8, 0).toInstant(zone), 240 + 120 * r.nextInt(4))
                    1 -> ScheduleRule.TimesOfDay(LocalDate(2026, 12, 1 + r.nextInt(10)), listOf(LocalTime(8, 0), LocalTime(20, 0)))
                    else -> ScheduleRule.AsNeeded(if (r.nextBoolean()) 360 else null, if (r.nextBoolean()) 2 else null)
                }
                meds += MedicationEntity(
                    id = id, name = name, strength = "${1 + r.nextInt(500)} mg", instructions = word(r, "Ins"),
                    scheduleJson = spec(rule), createdAt = 0, updatedAt = 1, updatedBy = "t", personId = owner,
                )
                if (owner == ghost) ghostRows++
                t.ids += id
                t.words += name
                t.words += meds.last().instructions
                repeat(4 + r.nextInt(10)) {
                    val planned = ms(1 + r.nextInt(13), r.nextInt(24), 15 * r.nextInt(4))
                    val status = DoseStatus.entries[r.nextInt(DoseStatus.entries.size)]
                    val note = word(r, "Note")
                    val dose = if (rule is ScheduleRule.AsNeeded) DoseEntity(
                        id = DoseLogic.asNeededId(id, "p${r.nextInt(1_000_000)}"), medicationId = id, plannedAt = planned,
                        status = DoseStatus.TAKEN, actualAt = planned, note = note, updatedAt = 1, updatedBy = "t", amount = 1.0, amountUnit = "tablet",
                    ) else DoseEntity(
                        id = DoseEntity.idFor(id, planned), medicationId = id, plannedAt = planned, status = status,
                        actualAt = if (status == DoseStatus.TAKEN) planned + r.nextInt(4) * 3_600_000L else null,
                        note = note, updatedAt = 1, updatedBy = "t",
                    )
                    doses += dose
                    t.ids += dose.id
                    t.words += note
                }
            }
            repeat(2 + r.nextInt(5)) { k ->
                // Disjoint ranges per owner: 35.x / 36.x / 37.x / 39.x °C (never x.0: "38.0 °C" is the fever threshold the
                // report prints); systolic 100s / 120s / 140s / 160s.
                val c = (listOf(350, 360, 370, 390)[idx] + 1 + r.nextInt(9)) / 10.0
                val sys = 100 + idx * 20 + r.nextInt(10)
                val dia = 50 + idx * 10 + r.nextInt(5)
                val v = VitalEntity(
                    id = "v$idx-$k-${r.nextInt(1_000_000)}", takenAt = ms(1 + r.nextInt(13), r.nextInt(24)),
                    temperatureC = c, temperatureEntered = c, temperatureUnit = "C",
                    systolic = sys, diastolic = dia, note = word(r, "Vnote"), updatedAt = 1, updatedBy = "t", personId = owner,
                )
                vitals += v
                if (owner == ghost) ghostRows++
                t.ids += v.id
                t.words += v.note
                t.temps += c
                t.systolic += sys
                t.bp += "$sys/$dia"
            }
            repeat(1 + r.nextInt(3)) { k ->
                val q = InstructionEntity(
                    id = "q$idx-$k-${r.nextInt(1_000_000)}", kind = if (k == 0) InstructionKind.GENERAL else InstructionKind.QUESTION,
                    text = word(r, "Ask"), done = r.nextBoolean(), answer = word(r, "Ans"), updatedAt = 1, updatedBy = "t", personId = owner,
                )
                instructions += q
                if (owner == ghost) ghostRows++
                t.ids += q.id
                t.words += q.text
                t.words += q.answer
            }
            val a = AppointmentEntity(
                id = "a$idx-${r.nextInt(1_000_000)}", title = word(r, "Visit"), date = "2026-12-${10 + r.nextInt(10)}",
                location = word(r, "Place"), updatedAt = 1, updatedBy = "t", personId = owner,
            )
            appointments += a
            if (owner == ghost) ghostRows++
            t.ids += a.id
            t.words += a.title
            t.words += a.location
        }
        val backup = Backup(
            exportedAt = now, prescriptions = emptyList(), medications = meds, doses = doses, vitals = vitals,
            instructions = instructions, appointments = appointments, version = Backup.CURRENT, people = people,
        )
        return Data(backup, tokens, ghostRows)
    }

    private fun Backup.input() = ReportInput(medications, doses, vitals, instructions, appointments)

    /** Every document made for [personId]: text summary, PDF document model (+ the model itself), report CSV, both CSVs. */
    private fun documents(d: Data, personId: String, lang: ReportLanguage): List<Pair<String, String>> {
        val scoped = d.backup.input().forPerson(personId)
        val m = DoctorReport.build(scoped, from, to, zone, now, includeNotes = true)
        val name = PersonChoice.name(personId, people, numbered)
        val header = ReportPeople.header("", name)
        val L = ReportLocale(lang, zone)
        val iso = { ms: Long -> isoMinute(ms, zone) }
        return listOf(
            "text" to buildTextSummary(m, L, header),
            "pdf" to buildDocument(m, L, header).joinToString("\n"),
            "model" to m.toString(),
            "report-csv" to buildDosesCsv(scoped, m, zone, name),
            "doses-csv" to personCsv(CsvKind.DOSES, d.backup, personId, name, now, iso).first,
            "vitals-csv" to personCsv(CsvKind.VITALS, d.backup, personId, name, now, iso).first,
        )
    }

    private fun assertNone(doc: Pair<String, String>, forbidden: List<String>, what: String, seed: Int, person: String) {
        val hit = forbidden.firstOrNull { it in doc.second }
        if (hit != null) fail("seed $seed, report for $person: ${doc.first} contains another person's $what")
    }

    @Test fun aReportOrCsvForOnePersonNeverContainsAnotherPersonsData() {
        var checked = 0
        for (seed in 1..25) {
            val d = generate(seed)
            assertEquals(d.ghostRows, ReportScope.unassignedCount(d.backup.input(), people.mapTo(HashSet()) { it.id }), "seed $seed")
            for (p in people) for (lang in ReportLanguage.entries) {
                val docs = documents(d, p.id, lang)
                for (o in owners - p.id) {
                    val t = d.tokens.getValue(o)
                    val otherName = people.firstOrNull { it.id == o }?.name
                    for (doc in docs) {
                        assertNone(doc, t.ids, "ids", seed, p.id)
                        assertNone(doc, t.words, "names or texts", seed, p.id)
                        assertNone(doc, listOfNotNull(otherName, o), "person", seed, p.id)
                        assertNone(doc, t.bp, "blood pressure", seed, p.id)
                        val temps = if (doc.first.endsWith("csv")) t.temps.map { "\"$it\"" } else t.temps.map { ReportLocale(lang, zone).celsius(it) }
                        assertNone(doc, temps, "temperatures", seed, p.id)
                        if (doc.first == "vitals-csv") assertNone(doc, t.systolic.map { "\"$it\"" }, "systolic", seed, p.id)
                    }
                }
                // The header names the person (2+ people): text and PDF.
                assertTrue(p.name in docs[0].second && p.name in docs[1].second, "seed $seed: ${p.id} not named")
                // The person's own medicines are there (the property isn't trivially true).
                val own = d.tokens.getValue(p.id)
                assertTrue(own.ids.first() in docs[2].second, "seed $seed: own medicine missing for ${p.id}")
                checked++
            }
        }
        assertEquals(25 * 3 * 2, checked)
    }
}
