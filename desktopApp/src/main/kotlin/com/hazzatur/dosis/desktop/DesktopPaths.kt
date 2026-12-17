package com.hazzatur.dosis.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Where Dosis keeps things on Linux (XDG base directories):
 *  - data:    `${XDG_DATA_HOME:-~/.local/share}/dosis` (database, settings, safety copies, lock file), 0700;
 *  - config:  `${XDG_CONFIG_HOME:-~/.config}` (only `autostart/dosis.desktop`, when "Start at login" is on);
 *  - state:   `${XDG_STATE_HOME:-~/.local/state}/dosis` (JVM crash reports), 0700;
 *  - runtime: `$XDG_RUNTIME_DIR/dosis` (the tone file for pw-play), 0700, and `$XDG_RUNTIME_DIR/dosis.sock`;
 *    null without XDG_RUNTIME_DIR.
 * Relative XDG values are ignored, as the spec says.
 */
data class DesktopPaths(val data: Path, val configHome: Path, val state: Path, val runtime: Path?) {
    val database: Path get() = data.resolve("dosis.db")
    val settingsFile: Path get() = data.resolve("settings.preferences_pb")
    val safetyDir: Path get() = data.resolve("safety")
    val lockFile: Path get() = data.resolve("dosis.lock")
    /** Directly in XDG_RUNTIME_DIR (0700 by spec): a unix socket path must stay under 108 bytes. */
    val showSocket: Path? get() = runtime?.parent?.resolve("dosis.sock")
    val autostartFile: Path get() = configHome.resolve("autostart").resolve("dosis.desktop")

    /** Creates the private folders (0700). Call before anything opens a file in them. */
    fun createDirs() {
        PrivateFiles.dir(data)
        PrivateFiles.dir(safetyDir)
        runCatching { PrivateFiles.dir(state) }
        runtime?.let { r -> runCatching { PrivateFiles.dir(r) } }
    }

    companion object {
        fun resolve(env: Map<String, String> = System.getenv(), home: String = System.getProperty("user.home")): DesktopPaths {
            fun xdg(name: String, fallback: String): Path =
                env[name]?.takeIf { it.isNotBlank() && it.startsWith("/") }?.let { Paths.get(it) } ?: Paths.get(home, fallback)
            val runtime = env["XDG_RUNTIME_DIR"]?.takeIf { it.isNotBlank() && it.startsWith("/") }?.let { Paths.get(it, "dosis") }
            return DesktopPaths(
                data = xdg("XDG_DATA_HOME", ".local/share").resolve("dosis"),
                configHome = xdg("XDG_CONFIG_HOME", ".config"),
                state = xdg("XDG_STATE_HOME", ".local/state").resolve("dosis"),
                runtime = runtime,
            )
        }
    }
}

/** Owner-only files and folders, private from the moment they exist (never chmod-after-write for new files). */
object PrivateFiles {
    private val DIR = PosixFilePermissions.fromString("rwx------")
    private val FILE = PosixFilePermissions.fromString("rw-------")

    /** Creates [path] (and missing parents) as 0700; an existing Dosis folder is set back to 0700. */
    fun dir(path: Path): Path {
        if (Files.notExists(path)) {
            path.parent?.let { if (Files.notExists(it)) Files.createDirectories(it) }
            runCatching { Files.createDirectory(path, PosixFilePermissions.asFileAttribute(DIR)) }
                .onFailure { if (Files.notExists(path)) throw it }
        }
        runCatching { Files.setPosixFilePermissions(path, DIR) }
        return path
    }

    /** Creates an empty 0600 file if it doesn't exist; an existing one is set to 0600. */
    fun file(path: Path): Path {
        if (Files.notExists(path)) {
            runCatching { Files.createFile(path, PosixFilePermissions.asFileAttribute(FILE)) }
                .onFailure { if (Files.notExists(path)) throw it }
        }
        runCatching { Files.setPosixFilePermissions(path, FILE) }
        return path
    }

    /** Writes [bytes] atomically (0600 temp file in the same folder, then rename). */
    fun write(path: Path, bytes: ByteArray) {
        val dir = path.parent ?: Paths.get(".")
        val tmp = Files.createTempFile(dir, ".tmp-", ".part", PosixFilePermissions.asFileAttribute(FILE))
        try {
            Files.write(tmp, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.SYNC)
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    /** Sets every regular file directly in [dir] to 0600 (files that libraries created with the umask's mode). */
    fun tighten(dir: Path) {
        runCatching {
            Files.list(dir).use { s -> s.filter { Files.isRegularFile(it) }.forEach { runCatching { Files.setPosixFilePermissions(it, FILE) } } }
        }
    }
}
