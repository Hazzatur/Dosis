package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.ReplaceRestore
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.SyncRecord
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every sync table is handled by every hand-written per-table list (AP §3 / RT H7): push → clean, `restamp`,
 * `markAllDirty`, the stamp seed (`maxStamp`), `hasExchangedData`, the merger, backups and replace-restore. A table
 * added to [SyncTables.ALL] without its branches fails here (e.g. a person row that stays dirty forever would make
 * every run end at MAX_ROUNDS).
 */
class TableCoverageTest {
    private val wall = at(14, 9)
    private val now = wall.toEpochMilliseconds()

    /** One user-stamped, dirty row of [table], written straight to the DAO. */
    private suspend fun DosisRepository.insertRow(table: String, stamp: Long, id: String = "x-$table") {
        when (table) {
            SyncTables.PRESCRIPTION -> db.prescriptions().upsert(PrescriptionEntity(id = id, title = "Rx", updatedAt = stamp, updatedBy = device))
            SyncTables.MEDICATION -> db.medications().upsert(MedicationEntity(id = id, name = "Testamol", scheduleJson = "{}", createdAt = 1, updatedAt = stamp, updatedBy = device))
            SyncTables.DOSE -> db.doses().upsert(DoseEntity(id = "$id@1", medicationId = id, plannedAt = 1000, status = DoseStatus.TAKEN, actualAt = 1000, updatedAt = stamp, updatedBy = device))
            SyncTables.VITAL -> db.vitals().upsert(VitalEntity(id = id, takenAt = 1, pulse = 70, updatedAt = stamp, updatedBy = device))
            SyncTables.INSTRUCTION -> db.instructions().upsert(InstructionEntity(id = id, kind = InstructionKind.QUESTION, text = "Q?", updatedAt = stamp, updatedBy = device))
            SyncTables.APPOINTMENT -> db.appointments().upsert(AppointmentEntity(id = id, title = "Visit", date = "2026-12-20", updatedAt = stamp, updatedBy = device))
            SyncTables.PERSON -> db.people().upsert(PersonEntity(id = id, name = "Persona Uno", label = "Uno", updatedAt = stamp, updatedBy = device))
            else -> error("table $table has no row factory in TableCoverageTest: add one and its branches everywhere")
        }
    }

    private suspend fun dirtyOf(repo: DosisRepository, table: String): List<SyncRecord> =
        repo.dirtyRecords(100).filter { it.table == table }

    @Test fun everyTableSyncsCleanAndIsSeenByEveryBookkeepingList() = runTest {
        for (table in SyncTables.ALL) {
            val server = FakeSyncServer { now }
            val a = Device("phone-a", server, wall)
            val b = Device("phone-b", server, wall)
            try {
                a.repo.insertRow(table, now - 1000)
                assertEquals(1, dirtyOf(a.repo, table).size, "$table: dirtyRecords")
                assertFalse(a.repo.hasExchangedData(), "$table: nothing exchanged yet")

                // Push → clean (markPushed), and the run ends (no MAX_ROUNDS loop).
                val r = a.sync()
                assertTrue(table in r.acceptedTables, "$table: accepted")
                assertTrue(a.repo.dirtyRecords(100).isEmpty(), "$table: markPushed")
                assertTrue(a.repo.hasExchangedData(), "$table: hasExchangedData after a push")

                // B pulls only this table: hasExchangedData flips, the merger applied it.
                assertFalse(b.repo.hasExchangedData())
                val pulled = b.sync()
                assertEquals(1, pulled.pulled, "$table: pulled")
                assertEquals(1, pulled.applied, "$table: merged")
                assertTrue(b.repo.hasExchangedData(), "$table: hasExchangedData after a pull")
                assertTrue(ReplaceRestore.touchedServer(b.db, Backup.from(b.db, now)), "$table: touchedServer (everSynced) sees a pulled row")

                // markAllDirty queues it again; restamp moves its stamp.
                a.repo.markAllDirty()
                val again = dirtyOf(a.repo, table)
                assertEquals(1, again.size, "$table: markAllDirty")
                val moved = a.repo.restamp(again, now + 5)
                assertEquals(1, moved.size, "$table: restamp")
                assertEquals(now + 5, dirtyOf(a.repo, table).single().updatedAt)

                // The stamp clock is seeded from this table too (maxStamp).
                val c = Device("phone-c", server, wall)
                try {
                    c.repo.insertRow(table, now + 3_600_000L)
                    assertEquals(now + 3_600_000L, c.repo.hlc.peek(), "$table: maxStamp")
                } finally {
                    c.close()
                }

                // Backups carry it, and a replace-restore keeps it.
                val backup = Backup.from(a.db, now)
                val inBackup = when (table) {
                    SyncTables.PRESCRIPTION -> backup.prescriptions.size
                    SyncTables.MEDICATION -> backup.medications.size
                    SyncTables.DOSE -> backup.doses.size
                    SyncTables.VITAL -> backup.vitals.size
                    SyncTables.INSTRUCTION -> backup.instructions.size
                    SyncTables.APPOINTMENT -> backup.appointments.size
                    SyncTables.PERSON -> backup.people.size
                    else -> 0
                }
                assertEquals(1, inBackup, "$table: Backup.from")
                ReplaceRestore.replace(b.repo, backup)
                assertEquals(1, b.repo.dirtyRecords(100).count { it.table == table }, "$table: replace-restore")
            } finally {
                a.close(); b.close()
            }
        }
    }

    @Test fun replaceRestoreSeesSyncedPeople() = runTest {
        val db = memoryDb()
        val empty = memoryDb()
        try {
            val repo = DosisRepository(db, "phone", MutableClock(wall))
            db.people().upsert(PersonEntity(id = "p", name = "Persona Uno", label = "Uno", updatedAt = 5, updatedBy = "other", dirty = false))
            assertTrue(repo.hasExchangedData())
            assertTrue(ReplaceRestore.touchedServer(empty, Backup.from(db, now)), "a synced person in the file")
            assertTrue(ReplaceRestore.touchedServer(db, Backup.from(empty, now)), "a synced person here")
        } finally {
            db.close(); empty.close()
        }
    }
}
