package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.shared.sync.MergeRules
import com.hazzatur.dosis.shared.sync.SyncCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class MergeRulesTest {
    private val now = ms(12, 12)
    private fun dose(status: DoseStatus, at: Long, by: String, planned: Long = ms(12, 22), deleted: Boolean = false) =
        DoseEntity("m@1", "m", planned, status, actualAt = if (status == DoseStatus.TAKEN) planned else null,
            updatedAt = at, updatedBy = by, deleted = deleted, dirty = at > 0)
    private fun generated() = dose(DoseStatus.PLANNED, 0, "").copy(nextAlertAt = ms(12, 22), alertCount = 2, dirty = false)

    @Test fun lastWriteWinsLexicographically() {
        assertTrue(MergeRules.newer(2, "a", 1, "z"))
        assertTrue(MergeRules.newer(1, "b", 1, "a"))
        assertFalse(MergeRules.newer(1, "a", 1, "a"))
    }

    @Test fun anyUserRecordBeatsAGeneratedRowAndStopsItsAlert() {
        val taken = dose(DoseStatus.TAKEN, 5, "b")
        val merged = MergeRules.mergeDose(generated(), taken, now, markDirty = false)!!
        assertEquals(DoseStatus.TAKEN, merged.status)
        assertNull(merged.nextAlertAt)
        assertEquals(0, merged.alertCount)
        assertFalse(merged.dirty)
    }

    @Test fun equalKeysAreNoOpsAndOlderRecordsLose() {
        val local = dose(DoseStatus.TAKEN, 5, "a")
        assertNull(MergeRules.mergeDose(local, local.copy(dirty = false), now, false))
        assertNull(MergeRules.mergeDose(local, dose(DoseStatus.SKIPPED, 4, "z"), now, false))
    }

    @Test fun aLaterUndoBeatsAnOlderTakenAndReArms() {
        val local = dose(DoseStatus.TAKEN, 5, "a")
        val undo = dose(DoseStatus.PLANNED, 6, "b")
        val merged = MergeRules.mergeDose(local, undo, now, false)!!
        assertEquals(DoseStatus.PLANNED, merged.status)
        assertEquals(ms(12, 22), merged.nextAlertAt)
        // ...and an older TAKEN can't undo the undo.
        assertNull(MergeRules.mergeDose(merged, local, now, false))
    }

    @Test fun pastOrDeletedPlannedNeverRings() {
        assertNull(MergeRules.mergeDose(null, dose(DoseStatus.PLANNED, 6, "b", planned = ms(12, 6)), now, false)!!.nextAlertAt)
        assertNull(MergeRules.mergeDose(null, dose(DoseStatus.PLANNED, 6, "b", deleted = true), now, false)!!.nextAlertAt)
    }

    @Test fun generatedRowsNeverWinAndAreNeverInsertedFromOutside() {
        assertNull(MergeRules.mergeDose(null, generated(), now, false))
        assertNull(MergeRules.mergeDose(generated(), generated(), now, false))
    }

    @Test fun sameStatusKeepsTheLocalAlertCount() {
        val local = dose(DoseStatus.PLANNED, 5, "a").copy(alertCount = 3)
        val merged = MergeRules.mergeDose(local, dose(DoseStatus.PLANNED, 6, "b").copy(note = "n"), now, false)!!
        assertEquals(3, merged.alertCount)
    }

    // ----- medications -----
    private val zone = "America/Mexico_City"
    private fun spec(from: Long? = null) = ScheduleSpec(ScheduleRule.Interval(Instant.fromEpochMilliseconds(ms(11, 22)), 480), EndCondition.Days(5), zone,
        effectiveFrom = from?.let { Instant.fromEpochMilliseconds(it) })
    private fun med(at: Long, by: String, stoppedAt: Long? = null, deleted: Boolean = false, from: Long? = null, note: String = "") = MedicationEntity(
        id = "m", name = "Med A", instructions = note,
        scheduleJson = DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), spec(from)),
        stoppedAt = stoppedAt, createdAt = 1, updatedAt = at, updatedBy = by, deleted = deleted,
    )
    private val specOf: (MedicationEntity) -> ScheduleSpec? = { DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), it.scheduleJson) }

    @Test fun deletedIsSticky() {
        val m = MergeRules.mergeMedication(med(1, "a", deleted = true), med(9, "b", note = "edit"), specOf)!!
        assertTrue(m.row.deleted)
        assertEquals("edit", m.row.instructions)
        assertTrue(m.diverged)
    }

    @Test fun earliestStopWinsOverANewerEdit() {
        val m = MergeRules.mergeMedication(med(ms(12, 10), "a", stoppedAt = ms(12, 10)), med(ms(12, 11), "b", note = "edit"), specOf)!!
        assertEquals(ms(12, 10), m.row.stoppedAt)
        assertTrue(m.diverged)
        val two = MergeRules.mergeMedication(med(9, "a", stoppedAt = ms(12, 10)), med(8, "b", stoppedAt = ms(12, 9)), specOf)!!
        assertEquals(ms(12, 9), two.row.stoppedAt)
    }

    @Test fun aResumeWinsWithItsSchedule() {
        val stopped = med(ms(12, 10), "a", stoppedAt = ms(12, 10))
        val resumed = med(ms(13, 8), "b", from = ms(13, 9))
        val m = MergeRules.mergeMedication(stopped, resumed, specOf)!!
        assertNull(m.row.stoppedAt)
        assertFalse(m.diverged)
        // A newer edit made on the stopping side (unaware of the resume) keeps the resume's schedule.
        val later = med(ms(13, 12), "a", stoppedAt = ms(12, 10), note = "edit")
        val m2 = MergeRules.mergeMedication(resumed, later, specOf)!!
        assertNull(m2.row.stoppedAt)
        assertEquals(resumed.scheduleJson, m2.row.scheduleJson)
        assertEquals("edit", m2.row.instructions)
    }

    @Test fun anOldBackupWithAFutureEffectiveFromCannotUnStop() {
        val stopped = med(ms(12, 12), "a", stoppedAt = ms(12, 12))
        val oldEdit = med(ms(12, 10), "a", from = ms(12, 22)) // edited at 10:00 for a 22:00 start, then stopped at 12:00
        assertNull(MergeRules.mergeMedication(stopped, oldEdit, specOf))
    }

    @Test fun codecStripsDeviceLocalFieldsAndRoundTrips() {
        val d = dose(DoseStatus.TAKEN, 5, "a").copy(nextAlertAt = 99, alertCount = 3, note = "n")
        val r = SyncCodec.encode(d)
        assertFalse(r.data.contains("nextAlertAt") || r.data.contains("alertCount") || r.data.contains("dirty"))
        val back = SyncCodec.decodeDose(r)!!
        assertEquals(d.copy(nextAlertAt = null, alertCount = 0, dirty = false), back)
        // The envelope is authoritative, unknown keys are ignored, a mismatched id is refused.
        assertEquals(7, SyncCodec.decodeDose(r.copy(updatedAt = 7))!!.updatedAt)
        assertNotNull(SyncCodec.decodeDose(r.copy(data = r.data.replace("{", "{\"future\":1,"))))
        assertNull(SyncCodec.decodeDose(r.copy(id = "other")))
        assertNull(SyncCodec.decodeDose(r.copy(enc = 1)))
        assertNull(SyncCodec.decodeMedication(r))
    }
}
