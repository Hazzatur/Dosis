package com.hazzatur.dosis.data

import com.hazzatur.dosis.shared.importer.Backup
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The pinned pre-v0.7 safety copy (plan v0.7 §3, RT M4): the newest version-1 copy is kept forever, outside the
 * rotation. Synthetic content only (empty backups).
 */
class AutoBackupPinTest {
    private val root: File = Files.createTempDirectory("autobackup-pin").toFile()
    private val dir = File(root, AutoBackup.DIR)
    private var now = 1_797_000_000_000L
    private val warnings = mutableListOf<String>()
    private val backup = AutoBackup(
        dirOf = { dir },
        // What v0.7 writes: a version-2 backup.
        snapshot = { t -> backupJson(2, t) },
        warn = { warnings += it },
        clock = { now },
    )

    @After fun cleanup() { root.deleteRecursively() }

    private fun backupJson(version: Int, at: Long) =
        """{"format":"dosis.backup","version":$version,"exportedAt":$at,"prescriptions":[],"medications":[],"doses":[],"vitals":[],"instructions":[],"appointments":[]}"""

    /** A copy as v0.6 left it in the folder. */
    private fun v06Copy(name: String, at: Long): File {
        dir.mkdirs()
        return File(dir, name).apply { writeText(backupJson(1, at)) }
    }

    @Test fun theNewestV1CopyIsPinnedBeforeRotationAndNeverDeleted() = runTest {
        v06Copy("20261201-080000-pre-sync.json", 1L)
        val newest = v06Copy("20261210-093000-pre-restore.json", 2L).readText()
        v06Copy("20261205-120000-pre-undo.json", 3L)

        repeat(AutoBackup.KEEP + 4) {
            now += 1_000L
            assertNotNull(backup.write("pre-restore"))
        }
        val list = backup.list()
        val pinned = list.filter { it.reason == AutoBackup.PINNED_V06 }
        assertEquals(1, pinned.size)
        assertEquals("20261210-093000-pinned-v06.json", pinned[0].file.name)
        assertEquals(newest, pinned[0].file.readText())
        assertEquals(1, Backup.decode(pinned[0].file.readText()).version)
        // Rotation keeps KEEP copies besides the pinned one; every v0.6 original rotated away.
        assertEquals(AutoBackup.KEEP, list.count { it.reason != AutoBackup.PINNED_V06 })
        assertTrue(list.none { it.file.name.endsWith("pre-sync.json") || it.file.name.endsWith("pre-undo.json") })
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test fun listingAloneShowsThePinnedCopy() {
        v06Copy("20261210-093000-pre-restore.json", 2L)
        val list = backup.list()
        assertEquals(listOf("20261210-093000-pinned-v06.json", "20261210-093000-pre-restore.json"), list.map { it.file.name }.sorted())
        // Same time as the copy it came from.
        assertEquals(list[0].at, list[1].at)
    }

    @Test fun onlyAVersion1CopyIsPinnedAndOnlyOnce() = runTest {
        v06Copy("20261201-080000-pre-sync.json", 1L)
        // A newer copy that is already version 2 (not readable by v0.6): skipped.
        File(dir, "20261211-080000-pre-restore.json").writeText(backupJson(2, 5L))
        // Unreadable leftovers are skipped too.
        File(dir, "20261212-080000-pre-undo.json").writeText("{not json")
        backup.list()
        assertEquals(listOf("20261201-080000-pinned-v06.json"), dir.list()!!.filter { "pinned" in it && it.endsWith(".json") })

        // Once per install: a later v1 file (e.g. copied in by hand) is not pinned again.
        v06Copy("20261213-080000-pre-sync.json", 6L)
        backup.list()
        now += 1_000L
        backup.write("pre-restore")
        assertEquals(1, backup.list().count { it.reason == AutoBackup.PINNED_V06 })
    }

    @Test fun aFreshInstallPinsNothing() = runTest {
        assertNotNull(backup.write("pre-sync"))
        assertTrue(backup.list().none { it.reason == AutoBackup.PINNED_V06 })
        assertTrue(warnings.isEmpty(), warnings.toString())
    }
}
