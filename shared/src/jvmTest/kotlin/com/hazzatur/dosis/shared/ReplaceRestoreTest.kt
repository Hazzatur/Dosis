package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.importer.ReplaceRestore
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** "Undo last restore" = replace from the pre-restore safety copy (synthetic data only). */
class ReplaceRestoreTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 17, 10))
    private var reminderCalls = 0
    private val repo = DosisRepository(db, "phone", clock, onRemindersChanged = { reminderCalls++ })

    @AfterTest fun close() = db.close()

    private fun nowMs() = clock.instant.toEpochMilliseconds()

    /** Values that must come back exactly (device-local alert bookkeeping and the dirty flag excluded). */
    private fun Backup.userState() = listOf(
        prescriptions.map { it.copy(dirty = false) }.toSet(),
        medications.map { it.copy(dirty = false) }.toSet(),
        doses.map { it.copy(dirty = false, nextAlertAt = null, alertCount = 0) }.toSet(),
        vitals.map { it.copy(dirty = false) }.toSet(),
        instructions.map { it.copy(dirty = false) }.toSet(),
        appointments.map { it.copy(dirty = false) }.toSet(),
    )

    /** The patient's own data before the restore: logged doses with amounts, a vital, a question, an appointment. */
    private suspend fun buildLocalState() {
        repo.importPrescription(PrescriptionFile.parse(WIDE_RX))
        val a = repo.med("Med A")
        val c = repo.med("Med C")
        repo.take(DoseEntity.idFor(a.id, ms(12, 10)), ms(12, 10, 5))
        repo.skip(DoseEntity.idFor(c.id, ms(12, 8)))
        repo.markUnknown(DoseEntity.idFor(c.id, ms(11, 20)))
        repo.takeAsNeeded(repo.med("Med E").id, ms(12, 13), note = "headache")
        repo.saveVital(repo.newVital(ms(12, 9)).copy(temperatureC = 38.2, temperatureEntered = 38.2, temperatureUnit = "C", note = "evening"))
        repo.saveInstruction(InstructionEntity(id = "q1", kind = InstructionKind.QUESTION, text = "Ask about X", answer = "Yes", done = true, updatedAt = 0, updatedBy = ""))
        repo.saveAppointment(AppointmentEntity(id = "ap1", title = "Lab", date = "2026-12-20", time = "09:30", updatedAt = 0, updatedBy = ""))
    }

    /** A backup from another phone that differs a lot (extra medicine, other logs, other notes). */
    private suspend fun foreignBackup(): Backup {
        val db2 = memoryDb()
        try {
            val other = DosisRepository(db2, "phone-2", MutableClock(at(12, 17, 30)))
            other.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
            other.importPrescription(PrescriptionFile.parse(WIDE_RX))
            val a = other.med("Med A")
            other.skip(DoseEntity.idFor(a.id, ms(12, 10)))                     // conflicts with the local TAKEN
            other.take(DoseEntity.idFor(other.med("Med D").id, ms(12, 9)), ms(12, 9, 10))
            other.saveMedication(other.med("Med C").copy(doseAmount = 2.0))   // newer edit, wins the merge
            other.saveVital(other.newVital(ms(12, 11)).copy(pulse = 99))
            other.saveAppointment(AppointmentEntity(id = "ap2", title = "Other", date = "2026-12-22", updatedAt = 0, updatedBy = ""))
            return Backup.from(db2, at(12, 17, 40).toEpochMilliseconds())
        } finally {
            db2.close()
        }
    }

    @Test fun replaceBringsBackTheExactStateBeforeTheRestore() = runTest {
        buildLocalState()
        // AutoBackup.write("pre-restore"): the same JSON the user exports, read back from disk.
        val pre = Backup.decode(Backup.encode(Backup.from(db, nowMs())))
        val before = pre.userState()

        clock.instant = at(12, 17, 45)
        val report = repo.restoreBackup(foreignBackup())
        assertTrue(report.applied > 0)
        val merged = Backup.from(db, nowMs())
        assertTrue(merged.medications.size > pre.medications.size, "the restore added medicines")
        assertTrue(merged.userState() != before)

        // Some time passes; a dose is logged after the restore (the undo removes it; the dialog says so).
        clock.instant = at(12, 20, 5)
        repo.take(DoseEntity.idFor(repo.med("Med C").id, ms(12, 20)), ms(12, 20, 5))

        reminderCalls = 0
        ReplaceRestore.replace(repo, pre)
        assertTrue(reminderCalls > 0, "reminders recalculated")

        val after = Backup.from(db, nowMs())
        val now = after.userState()
        assertEquals(before[0], now[0], "prescriptions")
        assertEquals(before[1], now[1], "medications (incl. dose amounts)")
        assertEquals(before[3], now[3], "vitals")
        assertEquals(before[4], now[4], "instructions / questions")
        assertEquals(before[5], now[5], "appointments")
        // Doses: every row of the copy is back as it was (status, amount, note, stamps); the only extra rows are
        // generated future doses of the open-ended course (the planning window moved with the clock).
        @Suppress("UNCHECKED_CAST")
        val beforeDoses = before[2] as Set<DoseEntity>
        @Suppress("UNCHECKED_CAST")
        val nowDoses = now[2] as Set<DoseEntity>
        assertTrue(nowDoses.containsAll(beforeDoses), "missing: ${(beforeDoses - nowDoses).map { it.id }}")
        val extra = nowDoses - beforeDoses
        assertTrue(extra.all { it.status == DoseStatus.PLANNED && it.updatedAt == 0L && it.plannedAt > nowMs() }, "extra: $extra")

        // Specific facts, for readability.
        val a = repo.med("Med A")
        assertEquals(DoseStatus.TAKEN, db.doses().byId(DoseEntity.idFor(a.id, ms(12, 10)))!!.status)
        assertEquals(1.0, repo.med("Med C").doseAmount)
        assertEquals(DoseStatus.PLANNED, db.doses().byId(DoseEntity.idFor(repo.med("Med C").id, ms(12, 20)))!!.status)
        assertFalse(after.appointments.any { it.id == "ap2" })
        assertFalse(after.vitals.any { it.pulse == 99 })
        assertEquals(1, after.doses.count { it.note == "headache" && it.status == DoseStatus.TAKEN && it.amount == 1.0 })

        // No duplicates: one live row per (medication, time).
        val live = after.doses.filter { !it.deleted }
        assertEquals(live.size, live.map { it.medicationId to it.plannedAt }.toSet().size)
        assertEquals(pre.medications.size, after.medications.size)

        // Sync: user rows are queued again; generated rows never are.
        assertTrue(after.medications.all { it.dirty })
        assertTrue(after.doses.filter { it.updatedAt > 0 }.all { it.dirty })
        assertTrue(after.doses.filter { it.updatedAt == 0L }.none { it.dirty })
    }

    @Test fun pastPlannedDosesFromTheCopyNeverStartRinging() = runTest {
        buildLocalState()
        // The copy has future doses armed (nextAlertAt = plannedAt) ...
        val pre = Backup.decode(Backup.encode(Backup.from(db, nowMs())))
        assertTrue(pre.doses.any { it.status == DoseStatus.PLANNED && it.nextAlertAt != null && it.nextAlertAt!! < ms(13, 10, 30) })

        repo.restoreBackup(foreignBackup())
        // ... a day passes and the alarms ring as usual until they give up.
        clock.instant = at(13, 10, 30)
        repeat(6) {
            repo.collectDueAlerts()
            clock.instant = Instant.fromEpochMilliseconds(nowMs() + 11 * 60_000L)
        }
        assertTrue(db.doses().dueAlerts(nowMs()).isEmpty())

        ReplaceRestore.replace(repo, pre)

        // ... so after the undo those (now past) doses must not ring.
        assertTrue(repo.collectDueAlerts().isEmpty())
        val next = repo.nextAlertAt()
        assertTrue(next == null || next > nowMs(), "next alert $next must be in the future")
        val pastArmed = db.doses().everything().filter { !it.deleted && it.status == DoseStatus.PLANNED && it.plannedAt <= nowMs() && it.nextAlertAt != null }
        assertTrue(pastArmed.isEmpty(), "past doses armed: ${pastArmed.map { it.id }}")
        // Future doses do ring.
        assertTrue(db.doses().upcoming(nowMs(), 50).any { it.nextAlertAt == it.plannedAt })
    }

    @Test fun aPendingAlertKeepsItsStateAndNothingNewStarts() = runTest {
        buildLocalState()
        val pre = Backup.from(db, nowMs())
        repo.restoreBackup(foreignBackup())
        // A dose is due right now and has rung once.
        clock.instant = at(12, 20, 1)
        val ringing = repo.collectDueAlerts().values.flatten().map { it.id }.toSet()
        assertTrue(ringing.isNotEmpty())
        val dueBefore = db.doses().dueAlerts(Long.MAX_VALUE).map { it.id to it.nextAlertAt }.toSet()

        ReplaceRestore.replace(repo, pre)

        val dueAfter = db.doses().dueAlerts(Long.MAX_VALUE).filter { it.plannedAt <= nowMs() }.map { it.id to it.nextAlertAt }.toSet()
        assertTrue(dueBefore.containsAll(dueAfter), "new past alerts: ${dueAfter - dueBefore}")
        assertEquals(ringing, db.doses().dueAlerts(Long.MAX_VALUE).filter { it.plannedAt <= nowMs() }.map { it.id }.toSet())
    }

    @Test fun replaceTwiceIsStableAndUndoOfUndoWorks() = runTest {
        buildLocalState()
        val pre = Backup.from(db, nowMs())
        repo.restoreBackup(foreignBackup())
        val merged = Backup.from(db, nowMs())       // what AutoBackup.write("pre-undo") would save
        ReplaceRestore.replace(repo, pre)
        ReplaceRestore.replace(repo, pre)
        assertEquals(pre.userState()[1], Backup.from(db, nowMs()).userState()[1])
        ReplaceRestore.replace(repo, merged)
        assertEquals(merged.userState(), Backup.from(db, nowMs()).userState())
    }

    @Test fun undoIsBlockedOnceDataWentThroughASyncServer() = runTest {
        buildLocalState()
        val pre = Backup.from(db, nowMs())
        repo.restoreBackup(foreignBackup())
        assertFalse(ReplaceRestore.touchedServer(db, pre), "a backup from another phone is not a server")
        repo.markPushed(repo.dirtyRecords(5))
        assertTrue(ReplaceRestore.touchedServer(db, pre))
    }

    @Test fun remindersStoppedListsActiveMedsMissingFromBackup() = runTest {
        buildLocalState()
        val now = nowMs()
        val current = Backup.from(db, now)
        val a = repo.med("Med A").id
        val d = repo.med("Med D")
        // An older/other file: Med A absent, Med B stopped, Med C deleted, Med D under another id (same name, still
        // rings), Med E (as needed: never rings) absent.
        val gone = setOf(a, d.id, repo.med("Med E").id)
        val incoming = current.copy(
            medications = current.medications.filter { it.id !in gone }.map {
                when (it.name) {
                    "Med B" -> it.copy(stoppedAt = now - 60_000L)
                    "Med C" -> it.copy(deleted = true)
                    else -> it
                }
            } + d.copy(id = "other-d"),
            doses = current.doses.filter { it.medicationId !in gone },
        )
        val stopped = ReplaceRestore.remindersStopped(current, incoming, now)
        assertEquals(listOf("Med A", "Med B", "Med C"), stopped)

        // A course that already ended here is not listed: on Dec 18 only Med A (10 days) still rings among A-C.
        assertEquals(listOf("Med A"), ReplaceRestore.remindersStopped(current, incoming, ms(18, 12)))
        // Nothing stops when the file has the same medicines.
        assertTrue(ReplaceRestore.remindersStopped(current, current, now).isEmpty())
        // An unreadable schedule in the file is listed, not hidden.
        val broken = current.copy(medications = current.medications.map { if (it.id == a) it.copy(scheduleJson = "{") else it })
        assertEquals(listOf("Med A"), ReplaceRestore.remindersStopped(current, broken, now))

        // It matches what the replace does: the listed medicines have no future reminder left; Med D still rings.
        ReplaceRestore.replace(repo, incoming)
        val future = db.doses().everything().filter { !it.deleted && it.status == DoseStatus.PLANNED && it.plannedAt > now }
        val meds = db.medications().everything().associateBy { it.id }
        val ringing = future.mapNotNull { meds[it.medicationId]?.name }.toSet()
        assertTrue(stopped.none { it in ringing }, "still ringing: $ringing")
        assertTrue("Med D" in ringing)
    }
}
