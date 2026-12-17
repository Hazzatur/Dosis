package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncRecord
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Every logged dose remembers the amount and unit it was logged with; editing a medication never rewrites history. */
class DoseSnapshotTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 9))
    private val repo = DosisRepository(db, "phone", clock)

    @AfterTest fun close() = db.close()

    private suspend fun dose(medId: String, d: Int, h: Int) = db.doses().byId(DoseEntity.idFor(medId, ms(d, h)))!!

    private suspend fun setAmount(name: String, amount: Double, unit: String = "tablet") {
        repo.saveMedication(repo.med(name).copy(doseAmount = amount, doseUnit = unit))
    }

    /** Product acceptance: 1 tab every 12 h; take 2, change the amount to 0.5, take 1 more -> Day/CSV show 1, 1, 0.5. */
    @Test fun anAmountEditNeverRewritesLoggedDoses() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val a = repo.med("Med A").id
        // Imported "already taken" is a logged dose too: snapshotted, stamped and dirty.
        val imported = dose(a, 11, 22)
        assertEquals(DoseStatus.TAKEN, imported.status)
        assertEquals(1.0, imported.amount)
        assertEquals("tablet", imported.amountUnit)
        assertTrue(imported.dirty && imported.updatedAt > 0)

        clock.instant = at(12, 10, 5)
        repo.take(DoseEntity.idFor(a, ms(12, 10)))
        setAmount("Med A", 0.5, "half tablet")
        clock.instant = at(12, 22, 5)
        repo.take(DoseEntity.idFor(a, ms(12, 22)))

        val med = repo.med("Med A")
        val logged = listOf(dose(a, 11, 22), dose(a, 12, 10), dose(a, 12, 22))
        assertEquals(listOf(1.0, 1.0, 0.5), logged.map { DoseLogic.amountOf(it, med) })
        assertEquals(listOf("tablet", "tablet", "half tablet"), logged.map { DoseLogic.unitOf(it, med) })
        // A planned dose shows what will be taken: the medication's current amount.
        val planned = dose(a, 13, 10)
        assertNull(planned.amount)
        assertEquals(0.5, DoseLogic.amountOf(planned, med))

        val csv = CsvExport.doses(db.doses().forMedication(a), mapOf(a to med), { it.toString() }, nowMs = ms(12, 23))
        val lines = csv.trim().lines()
        assertEquals(CsvExport.DOSES_HEADER, lines.first())
        assertTrue(lines.first().endsWith(",amount,unit"), "new columns are appended at the end")
        assertEquals(
            listOf("\"1\",\"tablet\"", "\"1\",\"tablet\"", "\"0.5\",\"half tablet\""),
            lines.drop(1).map { it.split(",").takeLast(2).joinToString(",") },
        )
    }

    @Test fun skipUnknownSlotAndPrnAllSnapshot() = runTest {
        repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
        val a = repo.med("Med A").id
        val b = repo.med("Med B").id
        setAmount("Med B", 5.0, "mL")
        clock.instant = at(12, 14, 1)
        repo.skip(DoseEntity.idFor(b, ms(12, 6)))
        repo.markUnknown(DoseEntity.idFor(a, ms(12, 10)))
        assertEquals(5.0 to "mL", dose(b, 12, 6).let { it.amount to it.amountUnit })
        assertEquals(1.0 to "tablet", dose(a, 12, 10).let { it.amount to it.amountUnit })

        // Re-logging keeps what was logged (the amount was changed in between).
        setAmount("Med A", 2.0)
        repo.take(DoseEntity.idFor(a, ms(12, 10)), ms(12, 10, 30))
        assertEquals(1.0, dose(a, 12, 10).amount)

        // Take all in a slot: each medication gets its own amount (the notification / alarm path).
        clock.instant = at(12, 22, 1)
        val previous = repo.takeAllInSlot(ms(12, 22))
        assertEquals(2, previous.size)
        assertEquals(2.0, dose(a, 12, 22).amount)
        assertEquals(5.0 to "mL", dose(b, 12, 22).let { it.amount to it.amountUnit })

        // As needed.
        setAmount("Med E", 1.5, "capsule")
        val prn = assertNotNull(repo.takeAsNeeded(repo.med("Med E").id, ms(12, 22)))
        assertEquals(1.5 to "capsule", db.doses().byId(prn.id)!!.let { it.amount to it.amountUnit })
    }

    @Test fun undoClearsTheSnapshot() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val a = repo.med("Med A").id
        val id = DoseEntity.idFor(a, ms(12, 10))
        clock.instant = at(12, 10, 5)
        repo.take(id)
        val taken = db.doses().byId(id)!!
        assertEquals(1.0, taken.amount)

        // TodayScreen's undo passes a copy of the TAKEN row with status = PLANNED.
        repo.restore(listOf(taken.copy(status = DoseStatus.PLANNED, actualAt = null)))
        val undone = db.doses().byId(id)!!
        assertEquals(DoseStatus.PLANNED, undone.status)
        assertNull(undone.amount)
        assertNull(undone.amountUnit)

        // Take all + undo with the returned previous rows.
        val prev = repo.takeAllInSlot(ms(12, 10))
        assertEquals(1.0, db.doses().byId(id)!!.amount)
        repo.restore(prev)
        assertNull(db.doses().byId(id)!!.amount)

        // Taking it again after an edit logs the new amount, not the undone one.
        setAmount("Med A", 0.5)
        repo.take(id)
        assertEquals(0.5, db.doses().byId(id)!!.amount)

        // Undo of a status change back to a logged row keeps that row's own snapshot.
        val before = db.doses().byId(id)!!
        setAmount("Med A", 3.0)
        repo.skip(id)
        assertEquals(0.5, db.doses().byId(id)!!.amount)
        repo.restore(listOf(before))
        assertEquals(DoseStatus.TAKEN to 0.5, db.doses().byId(id)!!.let { it.status to it.amount })
    }

    /** A v0.3 backup restores the logged amounts even though the medication's amount changed afterwards. */
    @Test fun v03BackupRoundTripsTheSnapshot() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val a = repo.med("Med A").id
        clock.instant = at(12, 10, 5)
        repo.take(DoseEntity.idFor(a, ms(12, 10)))
        setAmount("Med A", 0.5)
        val text = Backup.encode(Backup.from(db, clock.instant.toEpochMilliseconds()))
        assertTrue("\"amount\": 1.0" in text)
        assertEquals("dosis.backup", Backup.decode(text).format)
        assertEquals(Backup.CURRENT, Backup.decode(text).version) // v0.7: backups are version 2

        val db2 = memoryDb()
        try {
            val other = DosisRepository(db2, "phone-2", MutableClock(at(12, 11)))
            other.restoreBackup(Backup.decode(text))
            val med = other.med("Med A")
            assertEquals(0.5, med.doseAmount)
            val d = db2.doses().byId(DoseEntity.idFor(a, ms(12, 10)))!!
            assertEquals(DoseStatus.TAKEN, d.status)
            assertEquals(1.0, DoseLogic.amountOf(d, med))
            assertEquals(1.0, db2.doses().byId(DoseEntity.idFor(a, ms(11, 22)))!!.amount)
        } finally {
            db2.close()
        }
    }

    /** v0.2 wrote no amount keys: its backups still restore, and old rows show the medication's amount. */
    @Test fun v02BackupWithoutAmountKeysRestores() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val a = repo.med("Med A").id
        clock.instant = at(12, 10, 5)
        repo.take(DoseEntity.idFor(a, ms(12, 10)))
        val v03 = Json.parseToJsonElement(Backup.encode(Backup.from(db, clock.instant.toEpochMilliseconds()))).jsonObject
        val v02 = JsonObject(v03 + ("doses" to JsonArray(v03.getValue("doses").jsonArray.map {
            JsonObject(it.jsonObject - "amount" - "amountUnit")
        })))
        val text = v02.toString()
        assertFalse("amount\"" in text)

        val db2 = memoryDb()
        try {
            val other = DosisRepository(db2, "phone-2", MutableClock(at(12, 11)))
            val report = other.restoreBackup(Backup.decode(text))
            assertTrue(report.applied > 0)
            val med = other.med("Med A")
            val d = db2.doses().byId(DoseEntity.idFor(a, ms(12, 10)))!!
            assertEquals(DoseStatus.TAKEN, d.status)
            assertNull(d.amount)
            assertEquals(med.doseAmount, DoseLogic.amountOf(d, med))
            assertEquals(med.doseUnit, DoseLogic.unitOf(d, med))
        } finally {
            db2.close()
        }
    }

    /** v0.2's decoder (ignoreUnknownKeys, no amount fields) still reads a v0.3 backup. */
    @Test fun v02DecoderReadsAV03Backup() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val text = Backup.encode(Backup.from(db, clock.instant.toEpochMilliseconds()))
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(V02Backup.serializer(), text)
        assertEquals("dosis.backup", old.format)
        assertEquals(Backup.CURRENT, old.version) // v0.7 writes 2 (an older app then says "newer"); the shape still reads
        assertTrue(old.doses.any { it.status == "TAKEN" })
    }

    @Serializable private data class V02Dose(
        val id: String, val medicationId: String, val plannedAt: Long, val status: String = "PLANNED",
        val actualAt: Long? = null, val nextAlertAt: Long? = null, val alertCount: Int = 0, val note: String = "",
        val updatedAt: Long, val updatedBy: String, val deleted: Boolean = false, val dirty: Boolean = true,
    )

    @Serializable private data class V02Backup(val format: String, val version: Int, val exportedAt: Long, val doses: List<V02Dose>)

    @Test fun syncCarriesTheSnapshotAndReadsV02Records() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val a = repo.med("Med A").id
        val d = dose(a, 12, 10)
        val remote = d.copy(status = DoseStatus.TAKEN, actualAt = ms(12, 10), updatedAt = ms(12, 10, 1), updatedBy = "remote",
            amount = 0.25, amountUnit = "tablet")
        val rec = SyncCodec.encode(remote)
        assertTrue("\"amount\":0.25" in rec.data && "\"amountUnit\":\"tablet\"" in rec.data)
        assertEquals(remote.copy(dirty = false, nextAlertAt = null, alertCount = 0), SyncCodec.decodeDose(rec))
        repo.applyRemote(listOf(rec))
        assertEquals(0.25, db.doses().byId(d.id)!!.amount)

        // A v0.2 peer's record (the frozen golden request's dose) has no amount keys and still decodes.
        val golden = Json.parseToJsonElement(
            (File("../protocol/sync-v1-golden.json").takeIf { it.exists() } ?: File("protocol/sync-v1-golden.json")).readText()
        ).jsonObject
        val change = golden.getValue("request").jsonObject.getValue("changes").jsonArray.first().jsonObject
        val v02 = SyncRecord(
            SyncTables.DOSE, change.getValue("id").jsonPrimitive.content, change.getValue("updatedAt").jsonPrimitive.content.toLong(),
            change.getValue("updatedBy").jsonPrimitive.content, false, 0, change.getValue("data").jsonPrimitive.content,
        )
        assertFalse("amount" in v02.data)
        val decoded = assertNotNull(SyncCodec.decodeDose(v02))
        assertEquals(DoseStatus.TAKEN, decoded.status)
        assertNull(decoded.amount)
        assertNull(decoded.amountUnit)
    }

    /** Regression: as-needed logs never change a day's adherence ratio (Calendar Month / Week). */
    @Test fun tallyExcludesAsNeededFromTheRatio() {
        fun row(id: String, status: DoseStatus) = DoseEntity(id, "m", 1, status, updatedAt = 1, updatedBy = "x")
        val day = listOf(
            row("m@1", DoseStatus.TAKEN) to DoseState.TAKEN,
            row("m@2", DoseStatus.PLANNED) to DoseState.NOT_LOGGED,
            row("m@3", DoseStatus.PLANNED) to DoseState.UPCOMING,
            row(DoseLogic.asNeededId("m", "a"), DoseStatus.TAKEN) to DoseState.TAKEN,
            row(DoseLogic.asNeededId("m", "b"), DoseStatus.TAKEN) to DoseState.TAKEN,
        )
        assertEquals(DoseLogic.DayTally(total = 3, taken = 1, due = 2, asNeededTaken = 2), DoseLogic.tally(day))
        val prnOnly = day.filter { DoseLogic.isAsNeeded(it.first) }
        assertEquals(DoseLogic.DayTally(0, 0, 0, 2), DoseLogic.tally(prnOnly))
    }

    @Test fun csvBomIsOptional() {
        val plain = CsvExport.doses(emptyList(), emptyMap(), { it.toString() })
        assertFalse(plain.startsWith(CsvExport.BOM))
        val withBom = CsvExport.doses(emptyList(), emptyMap(), { it.toString() }, bom = true)
        assertTrue(withBom.startsWith("﻿" + CsvExport.DOSES_HEADER))
        assertEquals(listOf(0xEF, 0xBB, 0xBF), withBom.toByteArray(Charsets.UTF_8).take(3).map { it.toInt() and 0xFF })
        assertTrue(CsvExport.vitals(emptyList(), { it.toString() }, bom = true).startsWith(CsvExport.BOM))
    }
}
