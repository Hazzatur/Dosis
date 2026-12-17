package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.desktop.notify.NotifierCaps
import com.hazzatur.dosis.desktop.sound.AlarmTone
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Single instance, private files, XDG paths, autostart, safety copies, the services graph, log hygiene. */
class DesktopHostTest {
    private val root: Path = Files.createTempDirectory(Files.createDirectories(Paths.get("build/tmp")), "host")

    @After fun clean() { root.toFile().deleteRecursively() }

    private fun perms(p: Path) = PosixFilePermissions.toString(Files.getPosixFilePermissions(p))

    @Test fun xdgPaths() {
        val p = DesktopPaths.resolve(mapOf("XDG_DATA_HOME" to "/d", "XDG_CONFIG_HOME" to "/c", "XDG_STATE_HOME" to "/s", "XDG_RUNTIME_DIR" to "/r"), "/home/u")
        assertEquals(Paths.get("/d/dosis/dosis.db"), p.database)
        assertEquals(Paths.get("/c/autostart/dosis.desktop"), p.autostartFile)
        assertEquals(Paths.get("/s/dosis"), p.state)
        assertEquals(Paths.get("/r/dosis.sock"), p.showSocket)
        val q = DesktopPaths.resolve(mapOf("XDG_DATA_HOME" to "relative"), "/home/u")
        assertEquals(Paths.get("/home/u/.local/share/dosis"), q.data)
        assertEquals(Paths.get("/home/u/.config"), q.configHome)
        assertEquals(null, q.runtime)
    }

    @Test fun privateFilesFromCreation() {
        val d = PrivateFiles.dir(root.resolve("a/dosis"))
        assertEquals("rwx------", perms(d))
        val f = PrivateFiles.file(d.resolve("x"))
        assertEquals("rw-------", perms(f))
        PrivateFiles.write(d.resolve("y.json"), "{}".toByteArray())
        assertEquals("rw-------", perms(d.resolve("y.json")))
        Files.writeString(d.resolve("z"), "z")
        Files.setPosixFilePermissions(d.resolve("z"), PosixFilePermissions.fromString("rw-r--r--"))
        PrivateFiles.tighten(d)
        assertEquals("rw-------", perms(d.resolve("z")))
    }

    @Test fun singleInstanceAcrossProcesses() {
        val lock = root.resolve("dosis.lock")
        // Relative (the test runs in desktopApp/): an absolute path in the worktree is longer than sun_path's 108 bytes.
        val sock = Paths.get("build/tmp/si-${ProcessHandle.current().pid()}.sock")
        val first = SingleInstance(lock, sock)
        assertTrue(first.tryAcquire())
        var shown = 0
        first.serve { synchronized(this) { shown++ } }
        // A second JVM can't take the lock and asks the first to show its window.
        val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString()
        val p = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), SecondInstance::class.java.name, lock.toString(), sock.toString())
            .redirectErrorStream(true).start()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(7, p.exitValue(), p.inputStream.bufferedReader().readText())
        repeat(100) { if (synchronized(this) { shown } > 0) return@repeat; Thread.sleep(20) }
        assertEquals(1, synchronized(this) { shown })
        first.release()
        assertFalse(Files.exists(sock))
        // Released: the next process gets it.
        val again = SingleInstance(lock, sock)
        assertTrue(again.tryAcquire())
        again.release()
    }

    @Test fun autostartWritesAndRemovesTheEntry() {
        val file = root.resolve("config/autostart/dosis.desktop")
        val a = Autostart(file, Autostart.quote("/opt/My Apps/Dosis-0.5.0-x86_64.AppImage") + " --background")
        assertFalse(a.isEnabled())
        assertTrue(a.set(true))
        val text = Files.readString(file)
        assertTrue("Exec=\"/opt/My Apps/Dosis-0.5.0-x86_64.AppImage\" --background\n" in text, text)
        assertTrue("StartupWMClass=dosis" in text)
        assertEquals("rw-------", perms(file))
        // Moved AppImage: Exec follows on the next start.
        Autostart(file, Autostart.quote("/new/Dosis.AppImage") + " --background").refresh()
        assertTrue("Exec=\"/new/Dosis.AppImage\" --background" in Files.readString(file))
        assertTrue(a.set(false))
        assertFalse(Files.exists(file))
        assertFalse(Autostart(file, null).available)
        assertEquals("\"/a/\\\$b\\\"c\"", Autostart.quote("/a/\$b\"c"))
        assertEquals(null, Autostart.currentCommand(mapOf("APPIMAGE" to "relative")).takeIf { System.getProperty("jpackage.app-path") == null })
        assertEquals("\"/x/D.AppImage\" --background", Autostart.currentCommand(mapOf("APPIMAGE" to "/x/D.AppImage")))
    }

    @Test fun closeStopsBackgroundWorkBeforeClosingTheDatabase() = runBlocking<Unit> {
        val paths = DesktopPaths(root.resolve("data/dosis"), root.resolve("config"), root.resolve("state/dosis"), root.resolve("run/dosis"))
        val s = DesktopServices(paths, FakeNotifier(NotifierCaps.none("test")), FakeSound(), autostart = Autostart(paths.autostartFile, null), zones = null)
        val started = CompletableDeferred<Unit>()
        // Database work still running when the app quits (e.g. a sync pull).
        val job = s.scope.launch(Dispatchers.IO) {
            while (true) {
                s.db.doses().byIds(listOf("d1"))
                started.complete(Unit)
                yield()
            }
        }
        started.await()
        s.close()
        assertTrue(job.isCompleted, "background work must be stopped before the database closes")
    }

    @Test fun servicesOnDiskArePrivateAndSafetyCopiesWork() = runBlocking<Unit> {
        val paths = DesktopPaths(root.resolve("data/dosis"), root.resolve("config"), root.resolve("state/dosis"), root.resolve("run/dosis"))
        val s = DesktopServices(paths, FakeNotifier(NotifierCaps.none("test")), FakeSound(), autostart = Autostart(paths.autostartFile, null), zones = null)
        try {
            s.repo.importPrescription(PrescriptionFile.parse(TWICE_DAILY))
            s.settings.setOnboarded()
            assertTrue(s.settings.current().onboarded)
            assertEquals("rwx------", perms(paths.data))
            assertEquals("rw-------", perms(paths.database))
            val copy = assertNotNull(s.safetyCopies.write("pre-restore"))
            assertEquals("pre-restore", copy.reason)
            assertEquals("rw-------", perms(paths.safetyDir.resolve(copy.id)))
            assertEquals(1, s.safetyCopies.read(copy).medications.size)
            s.safetyCopies.markRestored(copy)
            assertEquals(copy, s.safetyCopies.undoTarget()?.copy)
            // Pruning (one copy per second, as in real use): the 5 newest plus the undo target stay.
            var t = 1_800_000_000_000L
            val copies = DesktopSafetyCopies(paths.safetyDir.resolve("p"), snapshot = { "{}" }, clock = { t += 1_000; t })
            val first = assertNotNull(copies.write("pre-restore"))
            copies.markRestored(first)
            repeat(7) { copies.write("pre-sync") }
            val left = copies.list()
            assertEquals(6, left.size)
            assertTrue(first in left)
            copies.clearUndo()
            assertEquals(null, copies.undoTarget())
            assertEquals("desktop", s.platform.name)
            assertTrue(s.sync is com.hazzatur.dosis.sync.CommonSyncController)
            assertFalse(s.sync.isConnected())
            // The clone guard saved this machine's fingerprint (hash of /etc/machine-id) in the 0600 sync state file.
            if (Files.isReadable(Paths.get("/etc/machine-id"))) assertTrue(Files.exists(paths.data.resolve("sync-state.json")))
            assertNotNull(s.reminders.honestyText)
            s.tightenFiles()
            Files.list(paths.data).use { l -> l.filter { Files.isRegularFile(it) }.forEach { assertEquals("rw-------", perms(it), it.fileName.toString()) } }
        } finally {
            s.close()
        }
    }

    @Test fun alarmToneIsAValidShortWav() {
        val wav = AlarmTone.wav()
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(44 + 22_050 * 2 * 2, wav.size, "2 s, 16-bit mono 22.05 kHz")
    }

    /** stderr is journal-visible: only Log.kt prints, and only literal codes (plus Main's one no-display line). */
    @Test fun logHygieneInSources() {
        val src = File(System.getProperty("dosis.repoRoot"), "desktopApp/src/main/kotlin")
        val problems = mutableListOf<String>()
        src.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            f.readLines().forEachIndexed { i, line ->
                val where = "${f.name}:${i + 1}"
                if (Regex("""\b(println|print|printStackTrace)\(|System\.(out|err)""").containsMatchIn(line)) {
                    val ok = (f.name == "Log.kt" && "System.err.println(it)" in line) ||
                        (f.name == "Main.kt" && "System.err.println(\"dosis: no graphical display" in line)
                    if (!ok) problems += "$where prints"
                }
                Regex("""Log\.w\(([^,)]*)""").findAll(line).forEach { m ->
                    if (!Regex("""^"[a-z0-9_]+"$""").matches(m.groupValues[1].trim()) && m.groupValues[1].trim() !in setOf("it", "code")) problems += "$where: Log.w needs a literal code"
                }
                if (Regex("""\.message\b|\.localizedMessage\b|stackTrace""").containsMatchIn(line)) problems += "$where reads an exception message"
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}

/** Run in a separate JVM by [DesktopHostTest.singleInstanceAcrossProcesses]: exit 7 = locked out and "show" sent. */
object SecondInstance {
    @JvmStatic fun main(args: Array<String>) {
        val si = SingleInstance(Paths.get(args[0]), Paths.get(args[1]))
        if (si.tryAcquire()) kotlin.system.exitProcess(1)
        kotlin.system.exitProcess(if (si.sendShow()) 7 else 2)
    }
}
