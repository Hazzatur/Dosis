package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.importer.ReplaceRestore
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.RestoreCollisionException
import com.hazzatur.dosis.shared.sync.PersonFields
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Backup v2, v1 restore into a chosen person, collision guard, v2 person mapping, replace-restore (plan v0.7 §3). */
class BackupPeopleTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 9))
    private val repo = DosisRepository(db, "phone", clock)
    private val others = ArrayList<androidx.room3.RoomDatabase>()

    @AfterTest fun close() { db.close(); others.forEach { it.close() } }

    private fun otherRepo(name: String): DosisRepository {
        val d = memoryDb().also { others += it }
        return DosisRepository(d, name, MutableClock(clock.instant))
    }

    /** [b] as a v0.6 app wrote it: version 1, no people, no person keys. */
    private fun v1(b: Backup): Backup {
        val o = Json.parseToJsonElement(Backup.encode(b)).jsonObject
        val keys = setOf("personId", "personAt", "personBy", "groupName")
        val v1 = JsonObject(o.filterKeys { it != "people" }.mapValues { (k, v) ->
            when {
                k == "version" -> JsonPrimitive(1)
                v is JsonArray -> JsonArray(v.map { r -> JsonObject(r.jsonObject.filterKeys { it !in keys }) })
                else -> v
            }
        })
        return Backup.decode(v1.toString())
    }

    @Test fun backupsAreVersion2WithPeople() = runTest {
        repo.seedPeople()
        repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00"))
        val b = Backup.from(db, 1)
        assertEquals(2, Backup.decode(Backup.encode(b)).version)
        assertEquals(b, Backup.decode(Backup.encode(b)))
        assertEquals(setOf(People.UNO, People.DOS), b.people.map { it.id }.toSet())
        assertEquals(1, Backup.decode(Backup.encode(b).replace("\"version\": 2", "\"version\": 1")).version)
        assertFailsWith<IllegalArgumentException> { Backup.decode(Backup.encode(b).replace("\"version\": 2", "\"version\": 3")) }
        // The v1 shape (no people, no person keys) still decodes: everything is the default person.
        val old = v1(b)
        assertEquals(1, old.version)
        assertTrue(old.medications.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L })
    }

    @Test fun aV1RestoreIntoDosKeepsExistingRowsAndPutsNewOnesOnDos() = runTest {
        // The v0.6 file: Testamol (already here, for Uno) + Placebina and a vital (new here).
        val old = otherRepo("old-phone")
        old.importFor(PersonEntity.DEFAULT_ID, dailyRx("Shared rx", "Testamol", "08:00"))
        old.importFor(PersonEntity.DEFAULT_ID, dailyRx("Dos rx", "Placebina", "20:00"))
        old.saveVital(old.newVital().copy(pulse = 72))
        val file = v1(Backup.from(old.db, 1))

        repo.seedPeople()
        // Testamol exists here under... Dos (same person as the target): no collision.
        val (_, testamol) = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Shared rx", "Testamol", "08:00"))
        repo.movePerson(testamol.id, People.DOS)
        val check = repo.checkRestore(file, People.DOS)
        assertFalse(check.refused)
        repo.restoreBackup(file, People.DOS)
        val meds = db.medications().all().associateBy { it.name }
        assertEquals(People.DOS, meds.getValue("Placebina").personId)
        assertTrue(meds.getValue("Placebina").personAt > 0, "new rows get a fresh person stamp")
        assertEquals(People.DOS, meds.getValue("Testamol").personId)
        assertEquals(People.DOS, db.vitals().everything().single().personId)
        assertEquals(People.DOS, db.prescriptions().everything().first { it.title == "Dos rx" }.personId)
    }

    @Test fun theCollisionGuardRefusesRowsOfAnotherPerson() = runTest {
        val old = otherRepo("old-phone")
        old.importFor(PersonEntity.DEFAULT_ID, dailyRx("Shared rx", "Testamol", "08:00"))
        val file = v1(Backup.from(old.db, 1))
        repo.seedPeople()
        val (_, m) = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Shared rx", "Testamol", "08:00"))
        repo.movePerson(m.id, People.UNO)

        val check = repo.checkRestore(file, People.DOS)
        assertEquals(setOf(People.UNO), check.collisionOwners)
        val before = Backup.from(db, 1)
        val e = assertFailsWith<RestoreCollisionException> { repo.restoreBackup(file, People.DOS) }
        assertEquals(setOf(People.UNO), e.owners)
        assertTrue(People.UNO !in (e.message ?: ""), "ids only, and only a count")
        assertEquals(before, Backup.from(db, 1), "nothing written")
        // restore_into: into the person that owns them instead.
        assertFalse(repo.checkRestore(file, People.UNO).refused)
        repo.restoreBackup(file, People.UNO)

        // Mixed owners (2+ people) → restore_collision_mixed.
        val old2 = otherRepo("old-2")
        old2.importFor(PersonEntity.DEFAULT_ID, dailyRx("Shared rx", "Testamol", "08:00"))
        old2.importFor(PersonEntity.DEFAULT_ID, dailyRx("Other rx", "Placebina", "08:00"))
        val (_, p) = repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Other rx", "Placebina", "08:00"))
        repo.movePerson(p.id, People.DOS)
        assertEquals(setOf(People.UNO, People.DOS), repo.checkRestore(v1(Backup.from(old2.db, 1)), PersonEntity.DEFAULT_ID).collisionOwners)
    }

    @Test fun aV2RestoreMapsAnotherHouseholdsDefaultPersonToANewPerson() = runTest {
        // A friend's v2 backup: his default person is named, so it must not merge into ours (RT H3).
        val friend = otherRepo("friend")
        friend.savePerson(PersonEntity.DEFAULT.copy(name = "Niño Prueba", label = "Niño"))
        friend.importFor(PersonEntity.DEFAULT_ID, dailyRx("Kid rx", "Placebina", "08:00"))
        val file = Backup.from(friend.db, 1)

        repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
        repo.importFor(PersonEntity.DEFAULT_ID, dailyRx("Uno rx", "Testamol", "08:00"))
        val check = repo.checkRestore(file)
        assertFalse(check.refused)
        val newId = check.remap.getValue(PersonEntity.DEFAULT_ID)
        assertNotEquals(PersonEntity.DEFAULT_ID, newId)
        assertEquals(listOf("Niño Prueba"), check.newPeople.map { it.name })

        repo.restoreBackup(file)
        assertEquals("Persona Uno", repo.person(PersonEntity.DEFAULT_ID)!!.name, "our name is untouched")
        assertEquals("Niño Prueba", repo.person(newId)!!.name)
        val meds = db.medications().all().associateBy { it.name }
        assertEquals(newId, meds.getValue("Placebina").personId)
        assertEquals(PersonEntity.DEFAULT_ID, meds.getValue("Testamol").personId)
        assertEquals(newId, db.instructions().everything().first { it.text.contains("Placebina") }.personId)
        // Restoring it again maps the same way (no second copy).
        repo.restoreBackup(file)
        assertEquals(2, db.medications().all().size)
    }

    @Test fun aV2RestoreOfTheSameHouseholdKeepsPeople() = runTest {
        repo.seedPeople()
        repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00"))
        val file = Backup.from(db, 1)
        val fresh = otherRepo("new-phone")
        val check = fresh.checkRestore(file)
        assertTrue(check.remap.isEmpty())
        assertEquals(setOf("Persona Uno", "Persona Dos"), check.newPeople.map { it.name }.toSet())
        fresh.restoreBackup(file)
        assertEquals(People.UNO, fresh.db.medications().all().single().personId)
        assertEquals(setOf(PersonEntity.DEFAULT_ID, People.UNO, People.DOS), fresh.people().map { it.id }.toSet())
        // A medicine moved since the backup: v2 rows under a different person → refused (mixed).
        repo.movePerson(db.medications().all().single().id, People.DOS)
        assertEquals(setOf(People.DOS), repo.checkRestore(file).collisionOwners)
    }

    @Test fun replaceV2ReplacesPeopleAndV1KeepsThem() = runTest {
        repo.seedPeople()
        repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00"))
        repo.importFor(People.DOS, dailyRx("Dos rx", "Placebina", "08:00"))
        val current = Backup.from(db, 1)

        // v1 file into Dos: people stay, every row of the file is Dos's, Uno loses its data (listed first).
        val old = otherRepo("old")
        old.importFor(PersonEntity.DEFAULT_ID, dailyRx("Old rx", "Vitaminex", "09:00"))
        val file1 = v1(Backup.from(old.db, 1))
        assertEquals(listOf(People.UNO), ReplaceRestore.peopleLosingData(current, file1, People.DOS))
        val stopped = ReplaceRestore.remindersStopped(current, file1, clock.instant.toEpochMilliseconds(), personLabel = { id -> repoLabel(id) }, personForV1 = People.DOS)
        assertEquals(listOf("Dos: Placebina 75 mg", "Uno: Testamol 75 mg"), stopped)
        ReplaceRestore.replace(repo, file1, People.DOS)
        assertEquals(setOf(PersonEntity.DEFAULT_ID, People.UNO, People.DOS), repo.people().map { it.id }.toSet())
        assertEquals(listOf(People.DOS), db.medications().all().map { it.personId })
        assertTrue(db.medications().all().single().personAt > 0)

        // v2: people come from the file.
        ReplaceRestore.replace(repo, current)
        assertEquals(current.people.toSet(), db.people().everything().map { it.copy(dirty = false) }.toSet())
        assertEquals(setOf(People.UNO, People.DOS), db.medications().all().map { it.personId }.toSet())
        assertEquals(emptyList(), ReplaceRestore.peopleLosingData(Backup.from(db, 1), current))
    }

    private fun repoLabel(id: String) = when (id) { People.UNO -> "Uno"; People.DOS -> "Dos"; else -> "?" }

    @Test fun forPersonAndCsvNeverMixPeople() = runTest {
        repo.seedPeople()
        val mu = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        repo.importFor(People.DOS, dailyRx("Dos rx", "Placebina", "08:00"))
        repo.saveVital(repo.newVital(personId = People.UNO).copy(pulse = 70))
        repo.saveVital(repo.newVital(personId = People.DOS).copy(pulse = 99))
        clock.instant = at(14, 8, 5)
        repo.take(com.hazzatur.dosis.shared.db.DoseEntity.idFor(mu.id, ms(14, 8)))
        val all = Backup.from(db, 1)
        val uno = all.forPerson(People.UNO)
        assertEquals(listOf("Testamol"), uno.medications.map { it.name })
        assertTrue(uno.doses.all { it.medicationId == mu.id })
        assertEquals(listOf(70), uno.vitals.map { it.pulse })
        assertEquals(listOf(People.UNO), uno.people.map { it.id })
        assertTrue(uno.instructions.all { it.personId == People.UNO } && uno.instructions.isNotEmpty())

        val csv = CsvExport.doses(uno.doses, uno.medications.associateBy { it.id }, { it.toString() }, person = "Persona Uno")
        assertTrue(csv.lines().first().endsWith(",person"))
        assertTrue("Placebina" !in csv)
        assertTrue(csv.lines().filter { it.isNotBlank() }.drop(1).all { it.endsWith(",\"Persona Uno\"") })
        val vcsv = CsvExport.vitals(uno.vitals, { it.toString() }, person = "Persona Uno")
        assertTrue(vcsv.lines().first().endsWith(",person"))
        assertTrue("99" !in vcsv.lines().drop(1).joinToString())
        // Without a person, the v0.6 columns.
        assertEquals(CsvExport.DOSES_HEADER, CsvExport.doses(uno.doses, emptyMap(), { "" }).lines().first())
        assertTrue(uno.doses.any { it.status == DoseStatus.TAKEN })
    }

    @Test fun personFieldsSurviveABackupRoundTripAndPersonStampsAreKept() = runTest {
        repo.seedPeople()
        val m = repo.importFor(People.UNO, dailyRx("Uno rx", "Testamol", "08:00")).second
        repo.setGroup(m.id, "Vitaminas")
        val b = Backup.decode(Backup.encode(Backup.from(db, 1)))
        val med = b.medications.single()
        assertEquals(PersonFields(People.UNO, "Vitaminas", med.personAt, "phone"), PersonFields(med.personId, med.groupName, med.personAt, med.personBy))
        assertTrue(med.personAt > 0)
    }
}
