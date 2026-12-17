package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.report.ReportInput
import com.hazzatur.dosis.shared.report.ReportScope
import com.hazzatur.dosis.shared.report.forPerson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** DECIDED 4: a report (and the per-person backup / CSV) is for one person and never contains another's data. */
class ReportScopeTest {
    private val people = listOf(People.UNO, People.DOS, People.NINO)

    /** Random household: medicines, doses, vitals, questions and appointments spread over 3 people + 1 unknown id. */
    private fun household(seed: Int): ReportInput {
        val rnd = Random(seed)
        val owners = people + "person-unknown"
        val meds = (0 until 12).map { i ->
            MedicationEntity(id = "m$i", name = "Med $i", scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x",
                personId = owners[rnd.nextInt(owners.size)], deleted = rnd.nextInt(6) == 0)
        }
        val doses = (0 until 300).map { i ->
            val m = meds[rnd.nextInt(meds.size)]
            DoseEntity(id = "${m.id}@$i", medicationId = m.id, plannedAt = i * 1000L, status = DoseStatus.entries[rnd.nextInt(4)], updatedAt = 1, updatedBy = "x")
        } + DoseEntity(id = "orphan@1", medicationId = "gone", plannedAt = 1, status = DoseStatus.TAKEN, updatedAt = 1, updatedBy = "x")
        val vitals = (0 until 40).map { VitalEntity(id = "v$it", takenAt = it.toLong(), pulse = 60 + it, updatedAt = 1, updatedBy = "x", personId = owners[rnd.nextInt(owners.size)]) }
        val ins = (0 until 20).map { InstructionEntity(id = "i$it", kind = InstructionKind.QUESTION, text = "Q$it?", updatedAt = 1, updatedBy = "x", personId = owners[rnd.nextInt(owners.size)]) }
        val apts = (0 until 10).map { AppointmentEntity(id = "a$it", title = "Visit $it", date = "2026-12-20", updatedAt = 1, updatedBy = "x", personId = owners[rnd.nextInt(owners.size)]) }
        return ReportInput(meds, doses, vitals, ins, apts)
    }

    @Test fun aPersonsReportNeverContainsAnotherPersonsData() {
        repeat(50) { seed ->
            val all = household(seed)
            for (p in people) {
                val r = all.forPerson(p)
                val medIds = r.medications.map { it.id }.toSet()
                assertTrue(r.medications.all { it.personId == p })
                assertTrue(r.doses.all { it.medicationId in medIds })
                assertTrue(r.vitals.all { it.personId == p })
                assertTrue(r.instructions.all { it.personId == p })
                assertTrue(r.appointments.all { it.personId == p })
                // Nothing of theirs is lost either.
                assertEquals(all.medications.count { it.personId == p }, r.medications.size)
                assertEquals(all.doses.count { d -> all.medications.any { it.id == d.medicationId && it.personId == p } }, r.doses.size)
                assertEquals(all.vitals.count { it.personId == p }, r.vitals.size)
                // The per-person backup (CSV source) agrees.
                val b = Backup(exportedAt = 1, prescriptions = emptyList(), medications = all.medications, doses = all.doses,
                    vitals = all.vitals, instructions = all.instructions, appointments = all.appointments).forPerson(p)
                assertEquals(r.medications, b.medications)
                assertEquals(r.doses, b.doses)
                assertEquals(r.vitals, b.vitals)
            }
        }
    }

    @Test fun unknownPeopleAreCountedAndTheCheckCatchesMixing() {
        val all = household(1)
        val unassigned = ReportScope.unassignedCount(all, people.toSet())
        val expected = all.medications.count { !it.deleted && it.personId == "person-unknown" } +
            all.vitals.count { it.personId == "person-unknown" } + all.instructions.count { it.personId == "person-unknown" } +
            all.appointments.count { it.personId == "person-unknown" }
        assertEquals(expected, unassigned)
        assertTrue(unassigned > 0)
        assertFailsWith<IllegalStateException> { ReportScope.check(all, People.UNO) }
        ReportScope.check(all.forPerson(People.UNO), People.UNO)
    }
}
