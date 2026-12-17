package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.editor.MedicationDraft
import com.hazzatur.dosis.shared.editor.RuleDraft
import com.hazzatur.dosis.shared.editor.from
import com.hazzatur.dosis.shared.editor.toEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.MergeRules
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The user's phone runs v0.1 today. Opening v0.2 on that database must not change any existing row
 * (ids, statuses, plannedAt, reminders), must not create past "not logged" doses, and the next alarm
 * must stay the same.
 */
class UpgradeTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 9))
    private val device = "phone-1"
    private val v01 = LegacyV01(db, device, clock)

    @AfterTest fun close() = db.close()

    private suspend fun snapshot(): Map<String, DoseEntity> = db.doses().everything().associateBy { it.id }

    private suspend fun notLogged(nowMs: Long): Set<String> =
        db.doses().everything().filter { !it.deleted }.groupBy { it.medicationId }
            .flatMap { (_, l) -> DoseLogic.classify(l, nowMs).filterValues { it == DoseState.NOT_LOGGED }.keys }.toSet()

    /** A v0.1 database with logged, skipped, undone, snoozed, re-alerted, stopped and open-ended data. */
    private suspend fun buildV01(): DosisRepository {
        v01.importPrescription(PrescriptionFile.parse(WIDE_RX))
        val probe = DosisRepository(db, device, clock) // read helpers only
        clock.instant = at(12, 10, 5)
        v01.take(DoseEntity.idFor(probe.med("Med A").id, ms(12, 10)))
        v01.take(DoseEntity.idFor(probe.med("Med C").id, ms(12, 8)), ms(12, 8))
        v01.skip(DoseEntity.idFor(probe.med("Med D").id, ms(11, 9)))
        // Take then undo in v0.1: a real-stamped, dirty PLANNED row, indistinguishable from a generated one.
        val prev = listOfNotNull(v01.take(DoseEntity.idFor(probe.med("Med B").id, ms(12, 6))))
        v01.restore(prev)
        clock.instant = at(12, 14)
        v01.collectDueAlerts()
        v01.snoozeSlot(ms(12, 14), 30)
        clock.instant = at(12, 15)
        v01.stopMedication(probe.med("Med C").id)
        v01.extendHorizons()
        return probe
    }

    @Test fun openingV02ChangesNothingAndKeepsTheNextAlarm() = runTest {
        buildV01()
        val before = snapshot()
        val nextBefore = db.doses().nextAlertAt()
        clock.instant = at(12, 15, 30)
        val notLoggedBefore = notLogged(clock.instant.toEpochMilliseconds())

        val repo = DosisRepository(db, device, clock)
        repo.extendHorizons() // what DosisApp.onCreate and the watchdog do
        repo.extendHorizons()

        val after = snapshot()
        before.forEach { (id, row) -> assertEquals(row, after[id], "row $id changed") }
        val added = after.keys - before.keys
        added.forEach { id ->
            val d = after.getValue(id)
            assertTrue(d.plannedAt > clock.instant.toEpochMilliseconds(), "new past row $id")
            assertTrue(MergeRules.isGenerated(d) && !d.dirty)
        }
        assertEquals(nextBefore, db.doses().nextAlertAt())
        assertEquals(ms(12, 14, 30), db.doses().nextAlertAt()) // the v0.1 snooze is kept
        assertEquals(notLoggedBefore, notLogged(clock.instant.toEpochMilliseconds()))

        // A day later the open-ended course grows into the future only.
        clock.instant = at(13, 16)
        val beforeNextDay = snapshot()
        repo.extendHorizons()
        val grown = snapshot().keys - beforeNextDay.keys
        assertTrue(grown.isNotEmpty())
        grown.forEach { assertTrue(snapshot().getValue(it).plannedAt > clock.instant.toEpochMilliseconds()) }
    }

    @Test fun adoptionOnlyChangesStampsOfPlannedRows() = runTest {
        buildV01()
        clock.instant = at(12, 15, 30)
        val repo = DosisRepository(db, device, clock)
        repo.extendHorizons()
        val before = snapshot()
        val nextBefore = db.doses().nextAlertAt()

        val adopted = repo.adoptLegacyPlannedDoses()
        assertTrue(adopted > 0)
        val after = snapshot()
        assertEquals(before.keys, after.keys)
        for ((id, b) in before) {
            val a = after.getValue(id)
            assertEquals(b.copy(updatedAt = 0, updatedBy = "", dirty = false), a.copy(updatedAt = 0, updatedBy = "", dirty = false))
            if (b.status == DoseStatus.PLANNED) assertTrue(MergeRules.isGenerated(a) && !a.dirty && a.updatedBy == "")
            else assertEquals(b, a, "logged row $id must keep its stamp")
        }
        assertEquals(nextBefore, db.doses().nextAlertAt())
        // Only logged doses are queued for sync; legacy PLANNED rows (including the v0.1 undo) are not.
        val pushed = repo.dirtyRecords(1000).filter { it.table == "dose" }
        assertEquals(before.values.count { it.status != DoseStatus.PLANNED }, pushed.size)
        // Idempotent, and a no-op once the database has synced.
        assertEquals(0, repo.adoptLegacyPlannedDoses())
    }

    @Test fun editingALegacyCourseReplacesItsFutureDosesWithoutDuplicates() = runTest {
        buildV01()
        clock.instant = at(12, 15, 30)
        val repo = DosisRepository(db, device, clock)
        repo.extendHorizons()
        val medB = repo.med("Med B")
        val history = db.doses().forMedication(medB.id)
        val draft = MedicationDraft.from(medB, repo.specOf(medB)).let {
            it.copy(rule = (it.rule as RuleDraft.Interval).copy(everyMinutes = 360))
        }
        repo.saveMedication(draft.toEntity(medB, history, at(12, 22), { "unused" }, clock.instant.toEpochMilliseconds()))

        val live = repo.liveDoses("Med B")
        val future = live.filter { it.plannedAt >= ms(12, 22) }
        assertEquals(listOf(ms(12, 22), ms(13, 4), ms(13, 10)), future.take(3).map { it.plannedAt })
        // 15 doses: 11 Dec 22:00, 12 Dec 06:00 (undone, still planned), 12 Dec 14:00 → 3 used, 12 left.
        assertEquals(12, future.size)
        assertEquals(future.size, future.map { it.plannedAt }.distinct().size)
        // Past rows are untouched; the 14:00 reminder (snoozed to 14:30) is still there.
        assertEquals(ms(12, 14, 30), db.doses().nextAlertAt())
        assertTrue(live.none { it.plannedAt in (ms(12, 15, 30) + 1) until ms(12, 22) })
    }
}
