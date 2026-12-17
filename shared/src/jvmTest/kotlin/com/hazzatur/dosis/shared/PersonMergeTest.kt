package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.PersonFields
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncTables
import com.hazzatur.dosis.shared.sync.personFields
import com.hazzatur.dosis.shared.sync.withPerson
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Merge rule 6 (plan v0.7 §4.2–4.3): person fields merge on their own stamp; heal; stamp-0 rows never heal. */
class PersonMergeTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(14, 9))
    private val repo = DosisRepository(db, "phone-a", clock)

    @AfterTest fun close() = db.close()

    private val schedule = """{"rule":{"type":"times","startDate":"2026-12-14","times":["08:00"]},"end":{"type":"count","count":3},"zoneId":"America/Mexico_City"}"""

    private fun med(at: Long, by: String, person: PersonFields = PersonFields.ABSENT, name: String = "Testamol", dirty: Boolean = false) =
        MedicationEntity(id = "m1", name = name, scheduleJson = schedule, createdAt = 1, updatedAt = at, updatedBy = by, dirty = dirty).withPerson(person)

    private fun stripped(m: MedicationEntity) = SyncCodec.stripPersonKeys(SyncCodec.encode(m))

    private val uno5 = PersonFields(People.UNO, "Vitaminas", 5_000, "phone-b")
    private val dos7 = PersonFields(People.DOS, "", 7_000, "phone-c")

    @Test fun codecReportsAndStripsThePersonKeys() {
        val r = SyncCodec.encode(med(10, "x", uno5))
        assertEquals(emptySet(), SyncCodec.missingKeys(r))
        assertTrue(SyncCodec.hasPerson(r))
        val s = SyncCodec.stripPersonKeys(r)
        assertEquals(SyncCodec.PERSON_KEYS, SyncCodec.missingKeys(s))
        assertFalse(SyncCodec.hasPerson(s))
        assertEquals(PersonFields.ABSENT, SyncCodec.decodeMedication(s)!!.personFields(), "decoding can't tell: missingKeys can")
        val v = SyncCodec.stripPersonKeys(SyncCodec.encode(VitalEntity(id = "v", takenAt = 1, updatedAt = 1, updatedBy = "x")))
        assertEquals(setOf("personId", "personAt", "personBy"), SyncCodec.missingKeys(v))
        assertEquals(emptySet(), SyncCodec.missingKeys(SyncCodec.encode(PersonEntity.DEFAULT)), "people have no person keys")
    }

    @Test fun personFieldsWinOnTheirOwnStampAndArentDirtied() = runTest {
        db.medications().upsert(med(9_000, "phone-a", uno5))
        // The row is older (rules 1–3 keep ours), but the assignment is newer: adopted, row not re-stamped, not dirtied.
        repo.applyRemote(listOf(SyncCodec.encode(med(8_000, "phone-c", dos7, name = "Old name"))))
        val m = db.medications().byId("m1")!!
        assertEquals(dos7, m.personFields())
        assertEquals("Testamol", m.name)
        assertEquals(9_000, m.updatedAt)
        assertFalse(m.dirty)
    }

    @Test fun equalRowStampsAdoptTheIncomingPersonFields() = runTest {
        // RT C3: a v0.6 phone stored the row without person fields; after the upgrade the full re-pull brings them.
        db.medications().upsert(med(9_000, "phone-b"))
        repo.applyRemote(listOf(SyncCodec.encode(med(9_000, "phone-b", uno5))))
        val m = db.medications().byId("m1")!!
        assertEquals(uno5, m.personFields())
        assertEquals(9_000, m.updatedAt)
        assertFalse(m.dirty)
        assertTrue(repo.dirtyRecords(10).isEmpty(), "nothing pushed")
    }

    @Test fun tiesKeepLocal() = runTest {
        db.medications().upsert(med(9_000, "phone-b", uno5))
        repo.applyRemote(listOf(SyncCodec.encode(med(9_500, "phone-b", uno5.copy(personId = People.DOS)))))
        assertEquals(uno5, db.medications().byId("m1")!!.personFields())
    }

    @Test fun absentKeysWithAStampedLocalHealTheServerCopy() = runTest {
        db.medications().upsert(med(9_000, "phone-b", uno5))
        // A v0.6 edit (newer row, no keys): its row fields win, the assignment is kept and re-published.
        repo.applyRemote(listOf(stripped(med(9_500, "phone-c", name = "Testamol forte"))))
        val m = db.medications().byId("m1")!!
        assertEquals("Testamol forte", m.name)
        assertEquals(uno5, m.personFields())
        assertTrue(m.dirty)
        assertEquals("phone-a", m.updatedBy)
        assertTrue(m.updatedAt > 9_500)
        val pushed = repo.dirtyRecords(10).single()
        assertTrue(SyncCodec.hasPerson(pushed))
        // A copy that already carries the same assignment doesn't heal again (converges).
        repo.markPushed(listOf(pushed))
        repo.applyRemote(listOf(pushed))
        assertTrue(repo.dirtyRecords(10).isEmpty())
    }

    @Test fun absentKeysTiedRowAlsoHeals() = runTest {
        // Epoch reset: a v0.6 device re-pushed the same row (same stamp) without keys first.
        db.medications().upsert(med(9_000, "phone-b", uno5))
        repo.applyRemote(listOf(stripped(med(9_000, "phone-b"))))
        assertTrue(db.medications().byId("m1")!!.dirty)
        assertTrue(SyncCodec.hasPerson(repo.dirtyRecords(10).single()))
    }

    @Test fun stampZeroRowsNeverHeal() = runTest {
        db.medications().upsert(med(9_000, "phone-b"))
        repo.applyRemote(listOf(stripped(med(9_500, "phone-c", name = "New"))))
        val m = db.medications().byId("m1")!!
        assertEquals("New", m.name)
        assertEquals(PersonFields.ABSENT, m.personFields())
        assertFalse(m.dirty)
        assertTrue(repo.dirtyRecords(10).isEmpty())
    }

    @Test fun aNewRowWithoutKeysIsTheDefaultPersonAndNeverPushed() = runTest {
        repo.applyRemote(listOf(stripped(med(9_000, "phone-c"))))
        val m = db.medications().byId("m1")!!
        assertEquals(PersonFields.ABSENT, m.personFields())
        assertTrue(repo.dirtyRecords(10).isEmpty())
    }

    @Test fun aPersonOnlyChangeNeverMakesAMedicationDiverge() = runTest {
        db.medications().upsert(med(9_000, "phone-a", uno5))
        repo.applyRemote(listOf(SyncCodec.encode(med(9_000, "phone-a", dos7))))
        val m = db.medications().byId("m1")!!
        assertEquals(dos7, m.personFields())
        assertEquals(9_000, m.updatedAt)
        assertFalse(m.dirty)
    }

    @Test fun theOtherOwnedTablesMergeTheSameWay() = runTest {
        val v = VitalEntity(id = "v1", takenAt = 1, updatedAt = 9_000, updatedBy = "phone-b", dirty = false).withPerson(uno5.copy(groupName = ""))
        db.vitals().upsert(v)
        repo.applyRemote(listOf(SyncCodec.stripPersonKeys(SyncCodec.encode(v.copy(pulse = 70, updatedAt = 9_500, updatedBy = "phone-c")))))
        val after = db.vitals().byId("v1")!!
        assertEquals(70, after.pulse)
        assertEquals(People.UNO, after.personId)
        assertTrue(after.dirty, "healed")
    }

    @Test fun theDefaultPersonCantBeDeletedBySync() = runTest {
        val tomb = PersonEntity(id = PersonEntity.DEFAULT_ID, name = "Persona Uno", label = "Uno", updatedAt = 9_000, updatedBy = "phone-b", deleted = true)
        repo.applyRemote(listOf(SyncCodec.encode(tomb)))
        val p = db.people().byId(PersonEntity.DEFAULT_ID)!!
        assertFalse(p.deleted)
        assertEquals("Persona Uno", p.name)
        // Other people: plain LWW, tombstones keep their name.
        val dos = PersonEntity(id = People.DOS, name = "Persona Dos", label = "Dos", updatedAt = 9_000, updatedBy = "phone-b")
        repo.applyRemote(listOf(SyncCodec.encode(dos)))
        repo.applyRemote(listOf(SyncCodec.encode(dos.copy(deleted = true, updatedAt = 9_100))))
        assertTrue(db.people().byId(People.DOS)!!.deleted)
        assertEquals("Dos", repo.everyone().first { it.id == People.DOS }.label)
        assertNull(repo.people().firstOrNull { it.id == People.DOS })
    }

    @Test fun aRestoreReStampsAPersonOnlyChangeSoItReachesTheServer() = runTest {
        db.medications().upsert(med(9_000, "phone-b", uno5))
        repo.applyRemote(listOf(SyncCodec.encode(med(9_000, "phone-b", dos7))), markDirty = true)
        val m = db.medications().byId("m1")!!
        assertEquals(dos7, m.personFields())
        assertTrue(m.dirty)
        assertTrue(m.updatedAt > 9_000)
    }

    @Test fun recordsOfEveryOwnedTableCarryThePersonKeys() {
        for (t in SyncTables.PERSON_OWNED) assertTrue(t in SyncTables.ALL)
        assertTrue(SyncTables.PERSON in SyncTables.ALL)
        assertFalse(SyncTables.DOSE in SyncTables.PERSON_OWNED, "a dose's person is its medication's")
    }
}
