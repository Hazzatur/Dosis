package com.hazzatur.dosis.desktop

import androidx.compose.ui.window.application
import com.hazzatur.dosis.desktop.engine.WindowControl
import com.hazzatur.dosis.desktop.notify.DbusNotifier
import com.hazzatur.dosis.desktop.sound.SilentSound
import com.hazzatur.dosis.desktop.sound.SystemAlarmSound
import com.hazzatur.dosis.desktop.ui.DesktopApp
import com.hazzatur.dosis.desktop.ui.WindowRequests
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import kotlin.system.exitProcess

/** Exit code when there is no display to show the window on. */
const val EXIT_NO_DISPLAY = 3

/**
 * Dosis for Linux. Options:
 *  - `--background`: start hidden in the tray (autostart);
 *  - `--import FILE`: import a prescription file at start (same as Settings → Import prescription);
 *  - `--test-reminder`: a test reminder 10 s after start (check notifications and sound from a terminal).
 * Order matters:
 *  1. a display, or one line on stderr and exit 3;
 *  2. the single-instance lock, BEFORE the database or settings are opened (a second launch asks the first one to
 *     show its window and exits 0);
 *  3. services, then `application(exitProcessOnExit = false)`: the reminder engine runs in a LaunchedEffect for as
 *     long as the application does, with or without a window; only Quit ends it.
 */
fun main(args: Array<String>) {
    val background = "--background" in args
    if (!hasDisplay()) {
        System.err.println("dosis: no graphical display (DISPLAY is not set or the X server can't be reached); Dosis needs a desktop session")
        exitProcess(EXIT_NO_DISPLAY)
    }
    setWmClass()

    val paths = DesktopPaths.resolve()
    try {
        paths.createDirs()
    } catch (e: Exception) {
        Log.w("data_dir_failed", e::class)
        exitProcess(1)
    }
    val instance = SingleInstance(paths.lockFile, paths.showSocket)
    if (!instance.tryAcquire()) {
        if (!background) instance.sendShow()
        exitProcess(0)
    }

    val requests = WindowRequests()
    val soundOff = System.getenv("DOSIS_SOUND") == "off"
    val services = DesktopServices(
        paths = paths,
        notifier = DbusNotifier(appIcon = writeIcon(paths)),
        sound = if (soundOff) SilentSound else SystemAlarmSound(paths.runtime),
        window = WindowControl { requests.raise() },
    )
    instance.serve { requests.raise() }
    // SIGTERM (logout, `kill`) skips the tray's Quit: still stop the sound and close our notifications, so a resident
    // "time for your medicine" isn't left behind for a process that no longer answers its buttons. Bounded to 2 s.
    Runtime.getRuntime().addShutdownHook(Thread {
        runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(2_000) { services.engine.shutdown() } } }
    })
    services.syncController.start()
    startupActions(services, args)
    services.autostart.refresh()

    application(exitProcessOnExit = false) {
        DesktopApp(services, requests, startHidden = background)
    }

    services.tightenFiles()
    services.close()
    instance.release()
    exitProcess(0)
}

/** `--import FILE` and `--test-reminder`. Outcomes are logged as codes only (never the file or its content). */
private fun startupActions(services: DesktopServices, args: Array<String>) {
    val importPath = args.indexOf("--import").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    services.scope.launch {
        if (importPath != null) {
            try {
                // AppRun runs Dosis from its state folder: a relative path is relative to where it was started.
                val f = java.io.File(importPath).let { if (it.isAbsolute) it else java.io.File(System.getenv("DOSIS_CWD") ?: ".", importPath) }
                require(f.length() <= 20L * 1024 * 1024) { "too large" }
                services.repo.importPrescription(PrescriptionFile.parse(f.readText()))
                Log.w("import_ok")
            } catch (e: Exception) {
                Log.w("import_failed", e::class)
            }
        }
        if ("--test-reminder" in args) services.engine.showTest()
    }
}

/** The notification icon as a file:// URI (the AppImage's icon isn't in the icon theme). Empty when it can't be written. */
private fun writeIcon(paths: DesktopPaths): String = runCatching {
    val bytes = DesktopPaths::class.java.getResourceAsStream("/dosis-64.png")!!.use { it.readBytes() }
    val f = paths.data.resolve("dosis-icon.png")
    PrivateFiles.write(f, bytes)
    f.toUri().toString()
}.getOrDefault("")

/** A reachable X display (Wayland sessions run XWayland). Never throws. */
fun hasDisplay(env: Map<String, String> = System.getenv()): Boolean {
    if (env["DISPLAY"].isNullOrBlank()) return false
    return try {
        if (GraphicsEnvironment.isHeadless()) return false
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.isNotEmpty()
    } catch (e: Throwable) {
        false
    }
}

/** WM_CLASS "dosis", so the desktop matches the window to dosis.desktop (needs --add-opens java.desktop/sun.awt.X11). */
private fun setWmClass() {
    runCatching {
        val tk = Toolkit.getDefaultToolkit()
        val f = tk.javaClass.getDeclaredField("awtAppClassName")
        f.isAccessible = true
        f.set(tk, "dosis")
    }
}
