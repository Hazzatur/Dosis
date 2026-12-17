package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The widget Take write: only the exact pending ids of one slot, in one transaction. Synthetic data only. */
class TakeSlotIfExactlyTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(12, 22, 5))
    private var remindersChanged = 0
    private var localChanges = 0
    private val repo = DosisRepository(db, "widget-device", clock, onRemindersChanged = { remindersChanged++ }, onLocalChange = { localChanges++ })

    @AfterTest fun close() = db.close()

    private suspend fun slotIds(at: Long) = db.doses().pendingInSlot(at).map { it.id }.sorted()

    @Test fun exactIdsAreTakenWithStampsSnapshotAndCallbacks() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val slot = ms(12, 22)
        val ids = slotIds(slot)
        assertEquals(2, ids.size) // Med A and Med B
        remindersChanged = 0; localChanges = 0
        val before = repo.hlc.stamp()

        val prev = assertNotNull(repo.takeSlotIfExactly(slot, ids.reversed()))
        assertEquals(ids, prev.map { it.id }.sorted())
        assertTrue(prev.all { it.status == DoseStatus.PLANNED })
        val rows = db.doses().byIds(ids)
        assertTrue(rows.all { it.status == DoseStatus.TAKEN })
        assertTrue(rows.all { it.actualAt == clock.now().toEpochMilliseconds() })
        assertTrue(rows.all { it.nextAlertAt == null })
        assertTrue(rows.all { it.dirty && it.updatedBy == "widget-device" && it.updatedAt > before })
        assertEquals(1, rows.map { it.updatedAt }.distinct().size) // one stamp for the whole slot
        assertTrue(rows.all { it.amount != null && it.amountUnit != null }) // amount snapshot taken
        assertEquals(1, remindersChanged)
        assertEquals(1, localChanges)
        // Reminders move on to the next slot (Med B at 06:00).
        assertEquals(ms(13, 6), repo.nextAlertAt())
    }

    @Test fun mismatchWritesNothing() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val slot = ms(12, 22)
        val ids = slotIds(slot)
        val snapshot = db.doses().everything()
        remindersChanged = 0; localChanges = 0

        assertNull(repo.takeSlotIfExactly(slot, ids.take(1))) // a subset
        assertNull(repo.takeSlotIfExactly(slot, ids + "other@1")) // a superset
        assertNull(repo.takeSlotIfExactly(slot + 60_000, ids)) // another slot
        assertNull(repo.takeSlotIfExactly(slot, emptyList()))
        assertNull(repo.takeSlotIfExactly(slot, ids + ids.first())) // duplicates
        assertEquals(snapshot, db.doses().everything())
        assertEquals(0, remindersChanged)
        assertEquals(0, localChanges)
    }

    @Test fun secondTapAndStaleTapWriteNothing() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val slot = ms(12, 22)
        val ids = slotIds(slot)
        assertNotNull(repo.takeSlotIfExactly(slot, ids))
        val after = db.doses().everything()
        // Double tap: the ids are TAKEN now, so the slot has no pending dose left.
        assertNull(repo.takeSlotIfExactly(slot, ids))
        assertEquals(after, db.doses().everything())
    }

    @Test fun halfLoggedElsewhereIsRefused() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val slot = ms(12, 22)
        val ids = slotIds(slot)
        // One of the two was logged in the app (or synced from another phone) after the widget rendered.
        repo.take(ids.first())
        val before = db.doses().everything()
        assertNull(repo.takeSlotIfExactly(slot, ids))
        assertEquals(before, db.doses().everything())
        // The remaining one alone is still accepted (a fresh render offers exactly that).
        assertNotNull(repo.takeSlotIfExactly(slot, ids.drop(1)))
    }

    @Test fun restoreUndoesAWidgetTake() = runTest {
        repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
        val slot = ms(12, 22)
        val prev = assertNotNull(repo.takeSlotIfExactly(slot, slotIds(slot)))
        // Today's per-dose Undo goes through restore(): the doses are pending again.
        repo.restore(prev)
        assertEquals(prev.map { it.id }.sorted(), slotIds(slot))
    }
}
