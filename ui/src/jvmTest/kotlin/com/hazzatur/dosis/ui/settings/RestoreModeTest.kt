package com.hazzatur.dosis.ui.settings

import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Replace-restore availability and backup decoding (synthetic data only). */
class RestoreModeTest {
    @Test fun replaceBlockedWhenSyncConnected() {
        assertEquals(ReplaceMode.BLOCKED_SYNC, RestoreMode.replace(syncConnected = true, touchedServer = false, ringing = false))
        assertEquals(ReplaceMode.BLOCKED_SYNC, RestoreMode.replace(syncConnected = true, touchedServer = true, ringing = false))
    }

    @Test fun replaceBlockedWhileRinging() {
        for (sync in listOf(false, true)) for (touched in listOf(false, true)) {
            assertEquals(ReplaceMode.BLOCKED_RINGING, RestoreMode.replace(sync, touched, ringing = true))
        }
    }

    @Test fun replaceAllowedOtherwise() {
        assertEquals(ReplaceMode.ALLOWED, RestoreMode.replace(syncConnected = false, touchedServer = false, ringing = false))
        // Disconnected but synced before: allowed, with the "reconnecting merges the server's data back" warning.
        assertEquals(ReplaceMode.ALLOWED_SYNCED_BEFORE, RestoreMode.replace(syncConnected = false, touchedServer = true, ringing = false))
        with(RestoreMode) {
            assertEquals(
                setOf(ReplaceMode.ALLOWED, ReplaceMode.ALLOWED_SYNCED_BEFORE),
                ReplaceMode.entries.filter { it.allowed }.toSet(),
            )
        }
    }

    private val sample = Backup(
        exportedAt = 1_797_000_000_000L,
        prescriptions = emptyList(),
        medications = listOf(
            MedicationEntity(id = "m1", name = "Med A", strength = "5 mg", scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x"),
            MedicationEntity(id = "m2", name = "Med B", scheduleJson = "{}", createdAt = 1, updatedAt = 1, updatedBy = "x", deleted = true),
        ),
        doses = emptyList(), vitals = emptyList(), instructions = emptyList(), appointments = emptyList(),
    )

    @Test fun bomPrefixedBackupDecodes() {
        val json = Backup.encode(sample)
        val withBom = CsvExport.BOM + json
        assertEquals(3, withBom.toByteArray(Charsets.UTF_8).size - json.toByteArray(Charsets.UTF_8).size, "EF BB BF")

        // A file the user picks (restore from backup).
        for (text in listOf(json, withBom)) {
            val p = RestoreMode.parse(text.toByteArray(Charsets.UTF_8))
            assertEquals(sample, p.backup)
            assertEquals(listOf("Med A 5 mg"), p.medNames)
            assertEquals(RestoreMode.Counts(meds = 1, loggedDoses = 0, readings = 0), p.counts)
        }
    }

    @Test fun somethingElseIsNotABackup() {
        assertFailsWith<NotABackup> { RestoreMode.parse((CsvExport.BOM + "\"a\",\"b\"\n").toByteArray(Charsets.UTF_8)) }
        assertFailsWith<NotABackup> { RestoreMode.parse(ByteArray(0)) }
        assertTrue(RestoreMode.parse(Backup.encode(sample.copy(medications = emptyList())).toByteArray()).medNames.isEmpty())
    }

    @Test fun aNewerBackupIsRefused() {
        // A picked file from a newer app fails to decode (v0.4: NotABackup); a copy object says so explicitly.
        assertFailsWith<NotABackup> { RestoreMode.parse(Backup.encode(sample.copy(version = 3)).toByteArray()) }
        assertFailsWith<NewerBackup> { RestoreMode.pendingFrom(sample.copy(version = 3)) }
        assertFailsWith<NotABackup> { RestoreMode.pendingFrom(sample.copy(format = "other")) }
    }
}
