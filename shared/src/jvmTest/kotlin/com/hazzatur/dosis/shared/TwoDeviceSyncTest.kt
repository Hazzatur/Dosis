package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.sync.MergeRules
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class TwoDeviceSyncTest {
    private var wall = at(12, 17, 10)
    private val server = FakeSyncServer { wall.toEpochMilliseconds() }
    private val a = Device("device-a", server, wall)
    private val b = Device("device-b", server, wall)
    private val devices = mutableListOf(a, b)

    @AfterTest fun close() = devices.forEach { it.close() }

    private fun setTime(i: Instant) { wall = i; devices.forEach { it.clock.instant = i } }

    private suspend fun syncAll(rounds: Int = 2) = repeat(rounds) { devices.forEach { it.sync() } }

    /** What the user sees: live doses by id → status, plus the medication rows that matter. */
    private suspend fun view(d: Device) = d.db.doses().everything().filter { !it.deleted }
        .associate { it.id to it.status } to d.db.medications().everything().associate { it.id to Triple(it.deleted, it.stoppedAt, it.scheduleJson) }

    private suspend fun assertConverged(vararg ds: Device) {
        val first = view(ds[0])
        ds.drop(1).forEach { assertEquals(first, view(it), "${it.name} differs from ${ds[0].name}") }
    }

    @Test fun importOnOneDeviceReachesTheOther() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        assertConverged(a, b)
        assertEquals(35, b.db.doses().forMedication(b.repo.med("Med A").id).size + b.repo.liveDoses("Med B").size)
        // Generated doses were rebuilt on B, not downloaded.
        assertTrue(server.requests.flatMap { it.changes }.none { it.table == "dose" && it.data.contains("\"PLANNED\"") })
        assertEquals(ms(12, 22), b.repo.nextAlertAt())
    }

    @Test fun remoteTakeStopsTheAlertAndUndoPropagates() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        val doseId = DoseEntity.idFor(a.repo.med("Med A").id, ms(12, 22))
        setTime(at(12, 21, 50))
        val prev = listOfNotNull(b.db.doses().byId(doseId))
        b.repo.take(doseId)
        syncAll()
        val onA = a.db.doses().byId(doseId)!!
        assertEquals(DoseStatus.TAKEN, onA.status)
        assertNull(onA.nextAlertAt)
        assertEquals(ms(12, 22), b.repo.nextAlertAt()) // Med B still due at 22:00
        // Undo on B after the TAKEN was pushed: the undo is newer and wins everywhere.
        setTime(at(12, 21, 51))
        b.repo.restore(prev)
        syncAll()
        val again = a.db.doses().byId(doseId)!!
        assertEquals(DoseStatus.PLANNED, again.status)
        assertEquals(ms(12, 22), again.nextAlertAt)
        assertTrue(!MergeRules.isGenerated(again)) // carries the undo's stamp
        // Re-pushing everything (as after an epoch change) cannot bring the old TAKEN back.
        a.repo.markAllDirty(); b.repo.markAllDirty()
        syncAll()
        assertEquals(DoseStatus.PLANNED, a.db.doses().byId(doseId)!!.status)
        assertConverged(a, b)
    }

    @Test fun concurrentEditsConvergeOnTheLaterOne() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        val medA = a.repo.med("Med A")
        setTime(at(12, 18))
        a.repo.saveMedication(medA.copy(instructions = "with food"))
        setTime(at(12, 18, 1))
        b.repo.saveMedication(b.repo.med("Med A").copy(instructions = "with water"))
        syncAll()
        assertEquals("with water", a.repo.med("Med A").instructions)
        assertConverged(a, b)
    }

    @Test fun stopIsStickyAgainstANewerOfflineEdit() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        setTime(at(12, 18))
        a.repo.stopMedication(a.repo.med("Med B").id)
        setTime(at(12, 19))
        b.repo.saveMedication(b.repo.med("Med B").copy(instructions = "after meals")) // B hasn't seen the stop
        syncAll(3)
        for (d in listOf(a, b)) {
            val m = d.repo.med("Med B")
            assertEquals(ms(12, 18), m.stoppedAt, d.name)
            assertEquals("after meals", m.instructions)
            assertTrue(d.repo.liveDoses("Med B").none { it.status == DoseStatus.PLANNED && it.plannedAt > ms(12, 18) })
        }
        // A new device that only sees the server's copy agrees too.
        val c = Device("device-c", server, wall).also { devices += it }
        c.sync()
        assertConverged(a, b, c)
    }

    @Test fun deleteIsStickyAndKeepsHistory() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        setTime(at(12, 18))
        a.repo.deleteMedication(a.repo.med("Med A").id)
        setTime(at(12, 19))
        b.repo.saveMedication(b.repo.med("Med A").copy(name = "Med A renamed"))
        syncAll(3)
        for (d in listOf(a, b)) {
            val m = d.db.medications().everything().first { it.id == a.db.medications().everything().first { x -> x.deleted }.id }
            assertTrue(m.deleted, d.name)
            val rows = d.db.doses().forMedication(m.id)
            assertEquals(listOf(DoseStatus.TAKEN), rows.map { it.status }, "only the logged first dose remains")
        }
        assertConverged(a, b)
    }

    @Test fun resumeWinsOverTheStopItResumes() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        syncAll()
        val id = a.repo.med("Med A").id
        setTime(at(13, 9))
        a.repo.stopMedication(id)
        syncAll()
        setTime(at(14, 9))
        b.repo.resumeMedication(id, ms(14, 10))
        syncAll()
        for (d in listOf(a, b)) {
            val m = d.repo.med("Med A")
            assertNull(m.stoppedAt, d.name)
            val live = d.repo.liveDoses("Med A")
            // Nothing between the stop and the resume.
            assertTrue(live.none { it.plannedAt in (ms(13, 9) + 1) until ms(14, 10) }, d.name)
            assertEquals(ms(14, 10), live.first { it.plannedAt > ms(13, 9) }.plannedAt)
        }
        assertConverged(a, b)
    }

    @Test fun asNeededDosesOnBothDevicesAreBothKept() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
        syncAll()
        val medE = a.repo.med("Med E").id
        val t = ms(12, 17)
        assertNotNull(a.repo.takeAsNeeded(medE, t))
        assertNotNull(b.repo.takeAsNeeded(medE, t)) // same millisecond, other phone
        syncAll()
        for (d in listOf(a, b)) {
            val prn = d.db.doses().forMedication(medE).filter(DoseLogic::isAsNeeded)
            assertEquals(2, prn.size, d.name)
            assertEquals(2, d.repo.asNeededCheck(medE, ms(12, 17, 30)).takenLast24h)
        }
        // Undo of one PRN entry propagates as a tombstone.
        val one = a.db.doses().forMedication(medE).first(DoseLogic::isAsNeeded)
        a.repo.undoAsNeeded(one.id)
        syncAll()
        assertEquals(1, b.db.doses().forMedication(medE).count(DoseLogic::isAsNeeded))
    }

    @Test fun epochChangePushesEverythingAgain() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        b.repo.saveVital(b.repo.newVital().copy(temperatureC = 38.2))
        syncAll()
        server.wipe()
        syncAll()
        val c = Device("device-c", server, wall).also { devices += it }
        c.sync()
        assertConverged(a, b, c)
        assertEquals(1, c.db.vitals().everything().size)
    }

    @Test fun cursorBeyondTheServerRotatesTheEpoch() = runTest {
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        a.sync()
        a.state.setCursor("fake:server", "999999")
        a.sync()
        val c = Device("device-c", server, wall).also { devices += it }
        c.sync()
        assertConverged(a, c)
    }

    @Test fun futureStampsAreRestampedAndRetriedOnce() = runTest {
        // Device B's clock is two days ahead.
        b.clock.instant = at(14, 17, 10)
        b.repo.saveVital(b.repo.newVital().copy(temperatureC = 37.0))
        val result = b.sync()
        assertEquals(0, result.rejected)
        assertEquals(1, server.size)
        assertTrue(b.repo.dirtyRecords(10).isEmpty())
        assertTrue(server.record("vital", b.db.vitals().everything().single().id)!!.updatedAt <= wall.toEpochMilliseconds())
    }

    @Test fun otherRejectionsStayDirtyWithoutLooping() = runTest {
        server.rejectRule = { if (it.table == "vital") "data_too_large" else null }
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        a.repo.saveVital(a.repo.newVital().copy(note = "x"))
        val requestsBefore = server.requests.size
        val r = a.sync()
        assertEquals(1, r.rejected)
        assertTrue(server.requests.size - requestsBefore < 5)
        assertEquals(listOf("vital"), a.repo.dirtyRecords(100).map { it.table })
    }

    @Test fun tooLargeBatchesAreSplit() = runTest {
        server.maxChanges = 3
        server.pageSize = 4
        a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        repeat(5) { a.repo.saveVital(a.repo.newVital().copy(pulse = 60 + it)) }
        a.sync()
        assertTrue(a.repo.dirtyRecords(100).isEmpty())
        b.sync() // pulls in pages of 4
        assertConverged(a, b)
        assertEquals(5, b.db.vitals().everything().size)
    }

    /**
     * Two phones that each imported the same prescription under v0.1 (same stable ids), B logging a dose
     * BEFORE A even imported. After both upgrade and sync, B's logged dose must win over A's legacy
     * generated row, which carried a newer real stamp.
     */
    @Test fun legacyPlannedRowsLoseToLoggedDosesFromAnotherPhone() = runTest {
        val dbA = memoryDb(); val dbB = memoryDb()
        val clockB = MutableClock(at(12, 9))
        val v01b = LegacyV01(dbB, "device-b", clockB)
        v01b.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val medA = dbB.medications().everything().first { it.name == "Med A" }.id
        val doseId = DoseEntity.idFor(medA, ms(12, 10))
        clockB.instant = at(12, 10, 2)
        v01b.take(doseId)
        val clockA = MutableClock(at(12, 11))
        LegacyV01(dbA, "device-a", clockA).importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        assertTrue(dbA.doses().byId(doseId)!!.updatedAt > dbB.doses().byId(doseId)!!.updatedAt)

        devices.forEach { it.close() }; devices.clear()
        setTime(at(12, 12))
        val a2 = Device("device-a", server, wall, db = dbA).also { devices += it }
        val b2 = Device("device-b", server, wall, db = dbB).also { devices += it }
        syncAll()
        assertEquals(DoseStatus.TAKEN, a2.db.doses().byId(doseId)!!.status)
        assertEquals(DoseStatus.TAKEN, b2.db.doses().byId(doseId)!!.status)
        assertConverged(a2, b2)
    }
}
