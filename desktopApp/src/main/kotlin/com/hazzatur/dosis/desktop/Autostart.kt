package com.hazzatur.dosis.desktop

import java.nio.file.Files
import java.nio.file.Path

/**
 * "Start at login": `$XDG_CONFIG_HOME/autostart/dosis.desktop` (XDG Autostart; KDE and GNOME read it), starting
 * Dosis hidden in the tray. The file exists ⇔ the switch is on. An AppImage can be moved or renamed, so [refresh]
 * rewrites `Exec` on every start. [command] is null when this build can't be started again by a path (a Gradle
 * run): the switch is then not offered.
 */
class Autostart(private val file: Path, private val command: String?) {
    val available: Boolean get() = command != null

    fun isEnabled(): Boolean = Files.isRegularFile(file)

    /** Turns it on or off. False when it could not be changed (the switch shows the real state). Never throws. */
    fun set(on: Boolean): Boolean = try {
        if (on) {
            val cmd = command ?: return false
            file.parent?.let { Files.createDirectories(it) }
            PrivateFiles.write(file, entry(cmd).toByteArray())
        } else {
            Files.deleteIfExists(file)
        }
        true
    } catch (e: Exception) {
        Log.w("autostart_failed", e::class)
        false
    }

    /** On every start: keeps `Exec` pointing at this copy of Dosis. */
    fun refresh() {
        if (isEnabled() && command != null) set(true)
    }

    companion object {
        /** How to start this copy again: `$APPIMAGE`, else the jpackage launcher; null otherwise. */
        fun currentCommand(env: Map<String, String> = System.getenv()): String? {
            val path = env["APPIMAGE"]?.takeIf { it.startsWith("/") }
                ?: System.getProperty("jpackage.app-path")?.takeIf { it.startsWith("/") }
                ?: return null
            return quote(path) + " --background"
        }

        /** Desktop Entry Exec quoting: always quoted; `"`, backtick, `$` and `\` escaped with a backslash. */
        fun quote(arg: String): String = buildString {
            append('"')
            for (c in arg) {
                if (c == '"' || c == '`' || c == '$' || c == '\\') append('\\')
                append(c)
            }
            append('"')
        }

        fun entry(command: String): String = """
            [Desktop Entry]
            Type=Application
            Name=Dosis
            Comment=Medication reminders
            Exec=$command
            Icon=dosis
            Terminal=false
            StartupWMClass=dosis
            X-GNOME-Autostart-enabled=true
            X-KDE-autostart-after=panel
        """.trimIndent() + "\n"
    }
}
