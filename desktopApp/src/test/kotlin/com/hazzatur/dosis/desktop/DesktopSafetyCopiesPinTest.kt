package com.hazzatur.dosis.desktop

import kotlinx.coroutines.runBlocking
import org.junit.After
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The pinned pre-v0.7 safety copy (plan §3, RT M4; same rule as Android's AutoBackup / AutoBackupPinTest): on the first
 * v0.7 list()/write(), the newest version-1 copy is copied once to `<its time>-pinned-v06.json`; rotation never counts
 * or deletes it.
 */
class DesktopSafetyCopiesPinTest {
    private val root: Path = Files.createTempDirectory(Files.createDirectories(Paths.get("build/tmp")), "pin")

    @After fun clean() { root.toFile().deleteRecursively() }

    private fun backup(version: Int, tag: String) =
        """{"format":"dosis.backup","version":$version,"exportedAt":0,"prescriptions":[],"medications":[],"doses":[],""" +
            """"vitals":[],"instructions":[],"appointments":[]${if (version >= 2) ""","people":[]""" else ""}}"""

    @Test fun newestV1CopyIsPinnedOnceAndNeverRotated() = runBlocking<Unit> {
        val dir = root.resolve("safety")
        var t = 1_800_000_000_000L
        // What v0.6 left: five version-1 copies (no pin marker).
        Files.createDirectories(dir)
        for (i in 1..5) Files.writeString(dir.resolve("20261210-08000$i-pre-sync.json"), backup(1, "v1"))
        val newestV1 = "20261210-080005-pre-sync.json"

        // v0.7 (version-2 snapshots): the first list() pins the newest version-1 copy.
        val v07 = DesktopSafetyCopies(dir, snapshot = { backup(2, "v2-$it") }, clock = { t += 1_000; t })
        val pinned = v07.list().filter { it.reason == DesktopSafetyCopies.PINNED_V06 }
        assertEquals(1, pinned.size)
        assertEquals(newestV1.substringBefore("-pre-sync"), pinned.single().id.substringBefore("-pinned-v06"), "same time as the copy")
        assertEquals(1, v07.read(pinned.single()).version)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve(pinned.single().id))))

        // Seven v0.7 copies later: the 5 newest are kept, the pinned one too (not counted).
        repeat(7) { v07.write("pre-sync") }
        val left = v07.list()
        assertEquals(6, left.size)
        assertEquals(5, left.count { it.reason == "pre-sync" })
        assertTrue(left.filter { it.reason == "pre-sync" }.all { v07.read(it).version == 2 })
        assertEquals(pinned.single(), left.single { it.reason == DesktopSafetyCopies.PINNED_V06 })

        // Once per install: deleting the pinned copy by hand does not bring it back.
        Files.delete(dir.resolve(pinned.single().id))
        assertEquals(0, v07.list().count { it.reason == DesktopSafetyCopies.PINNED_V06 })
    }

    @Test fun freshInstallPinsNothing() = runBlocking<Unit> {
        val dir = root.resolve("fresh")
        var t = 1_800_000_000_000L
        val copies = DesktopSafetyCopies(dir, snapshot = { backup(2, "x") }, clock = { t += 1_000; t })
        assertEquals(emptyList(), copies.list())
        copies.write("pre-restore")
        assertEquals(listOf("pre-restore"), copies.list().map { it.reason })
        assertTrue(Files.exists(dir.resolve("pinned-v06-done.txt")))
    }
}
