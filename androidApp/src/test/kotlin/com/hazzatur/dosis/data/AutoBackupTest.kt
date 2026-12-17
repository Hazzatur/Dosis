package com.hazzatur.dosis.data

import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Safety-copy folder logic (naming, rotation, undo target), with a fake snapshot (synthetic text only). */
class AutoBackupTest {
    private val root: File = Files.createTempDirectory("autobackup").toFile()
    private val dir = File(root, AutoBackup.DIR)
    private var now = 1_797_000_000_000L
    private var fail = false
    private val warnings = mutableListOf<String>()
    private val backup = AutoBackup(
        dirOf = { dir },
        snapshot = { t -> if (fail) error("boom") else """{"exportedAt":$t}""" },
        warn = { warnings += it },
        clock = { now },
    )

    @After fun cleanup() { root.deleteRecursively() }

    @Test fun aSafetyCopyStartingWithAByteOrderMarkReadsBack() {
        // A copy edited or re-saved by a spreadsheet/text tool can gain a UTF-8 BOM; restore must still read it.
        val sample = Backup.decode("""{"format":"dosis.backup","version":1,"exportedAt":1797000000000,"prescriptions":[],"medications":[],"doses":[],"vitals":[],"instructions":[],"appointments":[]}""")
        dir.mkdirs()
        val f = File(dir, "20261214-120000-pre-replace.json")
        f.writeText(CsvExport.BOM + Backup.encode(sample), Charsets.UTF_8)
        assertEquals(sample, backup.read(f))
    }

    @Test fun writesNamedFilesAtomicallyAndKeepsTheNewestFive() = runTest {
        val written = (1..7).map { i ->
            now += 1_000L
            assertNotNull(backup.write(if (i % 2 == 0) "pre-undo" else "Pre Restore!"))
        }
        val list = backup.list()
        assertEquals(AutoBackup.KEEP, list.size)
        assertEquals(written.takeLast(5).reversed().map { it.name }, list.map { it.file.name })
        assertTrue(list.all { Regex("""\d{8}-\d{6}-(pre-restore|pre-undo)\.json""").matches(it.file.name) })
        assertEquals("pre-restore", list.last().reason)
        // No temp files left behind.
        assertTrue(dir.listFiles()!!.none { it.name.startsWith(".tmp-") })
        assertEquals("""{"exportedAt":$now}""", list.first().file.readText())
    }

    @Test fun twoCopiesInTheSameSecondAreBothKeptInOrder() = runTest {
        val a = backup.write("pre-restore")!!
        val b = backup.write("pre-restore")!!
        assertTrue(a.name != b.name)
        assertEquals(listOf(b.name, a.name), backup.list().map { it.file.name })
        assertEquals(listOf("pre-restore", "pre-restore"), backup.list().map { it.reason })
    }

    @Test fun theUndoTargetSurvivesRotation() = runTest {
        val pre = backup.write("pre-restore")!!
        backup.markRestored(pre)
        repeat(8) { now += 1_000L; backup.write("pre-sync") }
        val t = assertNotNull(backup.undoTarget())
        assertEquals(pre.name, t.entry.file.name)
        assertTrue(pre.exists())
        assertEquals(AutoBackup.KEEP + 1, backup.list().size)
        backup.clearUndo()
        assertNull(backup.undoTarget())
        now += 1_000L
        backup.write("pre-sync")
        assertEquals(AutoBackup.KEEP, backup.list().size)
        assertTrue(!pre.exists())
    }

    @Test fun aFailedWriteReturnsNullAndLogsNoContent() = runTest {
        fail = true
        assertNull(backup.write("pre-restore"))
        assertEquals(listOf("safety backup failed: IllegalStateException"), warnings)
        assertTrue(backup.list().isEmpty())
    }

    @Test fun aMissingCopyMeansNothingToUndo() = runTest {
        val pre = backup.write("pre-restore")!!
        backup.markRestored(pre)
        pre.delete()
        assertNull(backup.undoTarget())
    }
}
