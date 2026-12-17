package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.editor.MedicationDraft
import com.hazzatur.dosis.shared.editor.from
import com.hazzatur.dosis.shared.editor.toEntity
import com.hazzatur.dosis.shared.repo.DeletePersonResult
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.ImportResult
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.repo.PersonRules
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** People CRUD, labels, import per person, move, editor round trip, PRN per person, re-key (plan v0.7 §2–§4.7). */
class PeopleRepoTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 7))
    private val repo = DosisRepository(db, "phone", clock)

    @AfterTest fun close() = db.close()

    private val numbered = { n: Int -> "Persona $n" }

    @Test fun theDefaultPersonIsAlwaysThereAndShowsAsPersonOneNeverMe() = runTest {
        assertNull(db.people().byId(PersonEntity.DEFAULT_ID), "fresh install: no row")
        val people = repo.people()
        assertEquals(listOf(PersonEntity.DEFAULT_ID), people.map { it.id })
        assertEquals(listOf(PersonEntity.DEFAULT_ID), repo.observePeople().first().map { it.id })
        val def = people.single()
        assertEquals("Persona 1", PersonLabel.display(def, people, numbered))
        assertEquals("Persona 1", PersonLabel.name(def, people, numbered))
        assertEquals("?", PersonLabel.display(null, people, numbered))
        assertTrue(listOf("Me", "Yo").none { PersonLabel.display(def, people, numbered).contains(it) })
        repo.ensureDefaultPerson()
        assertEquals(PersonEntity.DEFAULT, db.people().byId(PersonEntity.DEFAULT_ID))
        assertFalse(repo.hasExchangedData(), "the blank default row never counts as exchanged")
        assertTrue(repo.dirtyRecords(10).isEmpty(), "and is never pushed until named")
    }

    @Test fun labelsAndNames() = runTest {
        repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
        val dos = repo.addPerson("Persona Dos", "Dos")
        val people = repo.people()
        assertEquals(listOf("Uno", "Dos"), people.map { PersonLabel.display(it, people, numbered) })
        assertEquals("Persona", PersonLabel.display(dos.copy(label = ""), people, numbered), "no label: the name's first word")
        assertEquals("Un", PersonLabel.badge("Un")); assertEquals("U", PersonLabel.badge("Uno")); assertEquals("PD", PersonLabel.badge("Persona Dos"))

        assertEquals(PersonRules.LabelError.TAKEN, PersonRules.labelError(" uno ", people, dos.id))
        assertEquals(PersonRules.LabelError.TAKEN, PersonRules.labelError("DÓS", people, null), "accent and case insensitive")
        assertNull(PersonRules.labelError("Dos", people, dos.id), "its own label")
        assertEquals(PersonRules.LabelError.BLANK, PersonRules.labelError("  ", people, null))
        assertEquals(PersonRules.LabelError.TOO_LONG, PersonRules.labelError("Abcdefghijklm", people, null))
        assertEquals("Niño", PersonRules.suggestLabel("Niño Prueba", people))
        assertEquals("Persona T", PersonRules.suggestLabel("Persona Tres", listOf(PersonEntity(id = "x", label = "Persona", updatedAt = 1, updatedBy = ""))))
        assertEquals("Uno 2", PersonRules.suggestLabel("Uno", people))
        assertTrue(PersonRules.nameTaken("persona uno", people, dos.id))
        assertTrue(PersonRules.nameSimilar("Persona Tres", people, null))
        assertFalse(PersonRules.nameSimilar("Niño Prueba", people, null))
    }

    @Test fun deleteIsRefusedWhileInUseAndKeepsTheLabel() = runTest {
        val dos = repo.addPerson("Persona Dos", "Dos")
        assertEquals(DeletePersonResult.DefaultPerson, repo.deletePerson(PersonEntity.DEFAULT_ID))
        val m = repo.importFor(dos.id, dailyRx("Dos rx", "Testamol", "08:00")).second
        repo.stopMedication(m.id)
        val inUse = assertIs<DeletePersonResult.InUse>(repo.deletePerson(dos.id))
        assertEquals(1, inUse.usage.medications, "a stopped medicine still counts")
        repo.movePerson(m.id, PersonEntity.DEFAULT_ID)
        assertTrue(repo.personUsage(dos.id).isEmpty, "the prescription and its care plan moved with its only medicine")
        assertEquals(DeletePersonResult.Deleted, repo.deletePerson(dos.id))
        assertTrue(repo.people().none { it.id == dos.id })
        val tomb = repo.everyone().first { it.id == dos.id }
        assertEquals("Dos", tomb.label)
        assertTrue(tomb.deleted)
        assertTrue(repo.restorePerson(dos.id))
        assertTrue(repo.people().any { it.id == dos.id })
        assertTrue(repo.dirtyRecords(100).any { it.table == SyncTables.PERSON && it.id == dos.id })
    }

    @Test fun visiblePeopleHidesAnEmptyUnnamedDefault() = runTest {
        assertEquals(1, repo.visiblePeople().size)
        val dos = repo.addPerson("Persona Dos", "Dos")
        assertEquals(listOf(dos.id), repo.visiblePeople().map { it.id })
        repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx", "Testamol", "08:00"))
        assertEquals(2, repo.visiblePeople().size)
    }

    @Test fun importPerPerson() = runTest {
        repo.seedPeople()
        val file = dailyRx("Shared rx", "Testamol", "08:00")
        val (r1, m1) = repo.importFor(PersonEntity.DEFAULT_ID, file)
        assertEquals(ImportResult.Outcome.NEW, r1.outcome)
        assertEquals(DosisRepository.stableId("rx", "Shared rx", "", ""), r1.prescriptionId, "default person keeps the v0.6 ids")
        assertEquals(PersonEntity.DEFAULT_ID, m1.personId)

        // Same file for Uno: a second, namespaced course.
        val (r2, m2) = repo.importFor(People.UNO, file)
        assertEquals(ImportResult.Outcome.SAME_FILE_OTHER, r2.outcome)
        assertEquals(setOf(PersonEntity.DEFAULT_ID), r2.otherPeople)
        assertNotEquals(m1.id, m2.id)
        assertEquals(People.UNO, m2.personId)
        assertTrue(db.instructions().everything().filter { it.prescriptionId == r2.prescriptionId }.all { it.personId == People.UNO })

        // Again for Uno: nothing written.
        val before = db.medications().everything().size to db.doses().everything().size
        val r3 = repo.importPrescriptionInto(file, People.UNO)
        assertEquals(ImportResult.Outcome.ALREADY_SAME, r3.outcome)
        assertEquals(r2.prescriptionId, r3.prescriptionId)
        assertEquals(before, db.medications().everything().size to db.doses().everything().size)
        assertEquals(ImportResult.Outcome.ALREADY_SAME, repo.importPrescriptionInto(file, PersonEntity.DEFAULT_ID).outcome)

        // After moving the default course to Dos, importing for the default person can't reuse those ids (RT M2).
        repo.movePerson(m1.id, People.DOS)
        assertEquals(ImportResult.Outcome.ALREADY_SAME, repo.importPrescriptionInto(file, People.DOS).outcome, "found under Dos (default ids)")
        val r4 = repo.importPrescriptionInto(file, PersonEntity.DEFAULT_ID)
        assertEquals(ImportResult.Outcome.SAME_FILE_OTHER, r4.outcome)
        assertNotEquals(r1.prescriptionId, r4.prescriptionId)
        assertEquals(PersonEntity.DEFAULT_ID, db.medications().everything().first { it.prescriptionId == r4.prescriptionId }.personId)
        // The v0.6 entry point still works (default person).
        assertEquals(r4.prescriptionId, repo.importPrescription(file))
    }

    @Test fun importSeesAFileAnotherPersonImportedFirst() = runTest {
        repo.seedPeople()
        val file = dailyRx("Dos first", "Placebina", "09:00")
        val (r1, _) = repo.importFor(People.DOS, file)
        assertEquals(ImportResult.Outcome.NEW, r1.outcome)
        // The default person imports the same file afterwards: a second course for another person, and it says so.
        val (r2, m2) = repo.importFor(PersonEntity.DEFAULT_ID, file)
        assertEquals(ImportResult.Outcome.SAME_FILE_OTHER, r2.outcome)
        assertEquals(setOf(People.DOS), r2.otherPeople)
        assertEquals(PersonEntity.DEFAULT_ID, m2.personId)
        // So does a third person.
        val r3 = repo.importPrescriptionInto(file, People.UNO)
        assertEquals(ImportResult.Outcome.SAME_FILE_OTHER, r3.outcome)
        assertEquals(setOf(People.DOS, PersonEntity.DEFAULT_ID), r3.otherPeople)
        // And Dos again: nothing written.
        assertEquals(ImportResult.Outcome.ALREADY_SAME, repo.importPrescriptionInto(file, People.DOS).outcome)
    }

    @Test fun moveStampsThePersonFieldsAndRingsFollow() = runTest {
        repo.seedPeople()
        val m = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        clock.instant = at(14, 7, 30)
        repo.movePerson(m.id, People.DOS, "Vitaminas")
        val moved = db.medications().byId(m.id)!!
        assertEquals(People.DOS, moved.personId)
        assertEquals("Vitaminas", moved.groupName)
        assertEquals(moved.updatedAt, moved.personAt)
        assertTrue(moved.dirty)
        assertEquals(listOf("Vitaminas"), repo.groups(People.DOS))
        repo.setGroup(m.id, "")
        assertEquals(emptyList(), repo.groups(People.DOS))
        assertEquals(People.DOS, db.prescriptions().byId(m.prescriptionId!!)!!.personId)
    }

    @Test fun theEditorKeepsThePersonAndItsStamp() = runTest {
        repo.seedPeople()
        val m = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        val stamp = db.medications().byId(m.id)!!.personAt
        clock.instant = at(14, 7, 40)
        val draft = MedicationDraft.from(m, repo.specOf(m)).copy(instructions = "with food")
        repo.saveMedication(draft.toEntity(m, emptyList(), null, { "new" }, clock.instant.toEpochMilliseconds()))
        val after = db.medications().byId(m.id)!!
        assertEquals("with food", after.instructions)
        assertEquals(People.UNO, after.personId)
        assertEquals(stamp, after.personAt, "an edit that keeps the person keeps its stamp")
        // A new medicine for Dos from the editor.
        val fresh = draft.copy(id = null, name = "Placebina", personId = People.DOS).toEntity(null, emptyList(), null, { "new-med" }, clock.instant.toEpochMilliseconds())
        repo.saveMedication(fresh)
        val dosMed = db.medications().byId("new-med")!!
        assertEquals(People.DOS, dosMed.personId)
        assertTrue(dosMed.personAt > 0)
        // Vitals / questions: the same rule.
        val v = repo.newVital(personId = People.DOS)
        repo.saveVital(v)
        val savedV = db.vitals().byId(v.id)!!
        assertTrue(savedV.personAt > 0)
        clock.instant = at(14, 7, 50)
        repo.saveVital(savedV.copy(pulse = 80))
        assertEquals(savedV.personAt, db.vitals().byId(v.id)!!.personAt)
    }

    @Test fun prnRecentListsOnlyThatPersonsDoses() = runTest {
        repo.seedPeople()
        val prn = """{ "prescription": { "title": "%s" }, "medications": [ { "name": "%s", "schedule": { "rule": { "type": "prn", "minIntervalMinutes": 360, "maxPerDay": 3 }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } } ] }"""
        val uno = repo.importFor(People.UNO, com.hazzatur.dosis.shared.importer.PrescriptionFile.parse(prn.format("Uno prn", "Dolorin"))).second
        val nino = repo.importFor(People.NINO, com.hazzatur.dosis.shared.importer.PrescriptionFile.parse(prn.format("Kid prn", "Dolorin kids"))).second
        repo.takeAsNeeded(uno.id, ms(14, 6))
        repo.takeAsNeeded(nino.id, ms(14, 6, 30))
        val check = repo.asNeededCheck(nino.id, ms(14, 7))
        assertEquals(listOf("Dolorin kids"), check.recentAll.map { it.medicationName })
        assertEquals(listOf(uno.id), repo.recentTaken(People.UNO, ms(14, 7)).map { it.medicationId })
    }

    @Test fun rekeyTheDefaultPersonBeforeTheFirstConnect() = runTest {
        val m = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx", "Testamol", "08:00")).second
        repo.saveVital(repo.newVital().copy(pulse = 70))
        clock.instant = at(14, 7, 10)
        val id = repo.rekeyDefaultPerson("Persona Dos", "Dos")
        assertTrue(id.startsWith("person-") && id != PersonEntity.DEFAULT_ID)
        assertEquals(id, db.medications().byId(m.id)!!.personId)
        assertTrue(db.medications().byId(m.id)!!.personAt > 0)
        assertEquals(id, db.vitals().everything().single().personId)
        assertTrue(db.instructions().everything().all { it.personId == id })
        assertEquals(PersonEntity.DEFAULT, db.people().byId(PersonEntity.DEFAULT_ID))
        assertEquals("Persona Dos", repo.person(id)!!.name)
        assertTrue(repo.personUsage(PersonEntity.DEFAULT_ID).isEmpty)
        // Doses follow (their person is the medicine's).
        assertTrue(db.doses().forMedication(m.id).isNotEmpty())
        assertEquals(DoseEntity.idFor(m.id, ms(14, 8)), repo.doseAt(m, ms(14, 8)).id)
        // Reminder surfaces see ONE person (v0.6 words), not the empty default left behind.
        assertEquals(listOf(id), repo.everyoneShown().map { it.id })
        // A default that still owns a medicine stays.
        repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Rx two", "Placebina", "09:00"))
        assertEquals(setOf(PersonEntity.DEFAULT_ID, id), repo.everyoneShown().map { it.id }.toSet())
    }
}
