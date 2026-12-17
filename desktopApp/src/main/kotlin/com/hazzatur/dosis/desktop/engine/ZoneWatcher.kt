package com.hazzatur.dosis.desktop.engine

import com.hazzatur.dosis.desktop.Log
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId

/**
 * The JVM reads the time zone once; a laptop that travels (or `timedatectl set-timezone`) changes it while Dosis
 * runs. Every engine tick calls [refresh]: `TZ` wins when set (as for every other program), else the target of the
 * `/etc/localtime` symlink. When the zone changed, the JVM default is replaced, so java.time, kotlinx-datetime and
 * the UI's DateTimeText all follow it.
 */
class ZoneWatcher(
    private val env: () -> String? = { System.getenv("TZ") },
    private val localtime: Path = Paths.get("/etc/localtime"),
    private val apply: (String?) -> Unit = ::setJvmDefault,
    private val current: () -> String = { java.util.TimeZone.getDefault().id },
) {
    /** The zone id the system wants now, or null when it can't be told (then the JVM's own guess stays). */
    fun systemZoneId(): String? {
        env()?.trim()?.removePrefix(":")?.takeIf { it.isNotEmpty() }?.let { tz ->
            // TZ may be a zone id or a path into the zoneinfo database.
            val id = zoneFromPath(tz) ?: tz
            if (isValid(id)) return id
        }
        return runCatching {
            if (!Files.isSymbolicLink(localtime)) return null
            zoneFromPath(Files.readSymbolicLink(localtime).toString())
        }.getOrNull()?.takeIf(::isValid)
    }

    /** True when the zone changed (callers re-plan reminders and redraw times). Never throws. */
    fun refresh(): Boolean = try {
        val want = systemZoneId()
        if (want != null && want != current()) {
            apply(want)
            true
        } else {
            false
        }
    } catch (e: Exception) {
        Log.w("zone_refresh_failed", e::class)
        false
    }

    companion object {
        private fun zoneFromPath(p: String): String? {
            val i = p.indexOf("zoneinfo/")
            return if (i >= 0) p.substring(i + "zoneinfo/".length).removePrefix("posix/").removePrefix("right/") else null
        }

        private fun isValid(id: String): Boolean = id != "SYSTEM" && runCatching { ZoneId.of(id) }.isSuccess

        /** Replaces the JVM's default zone (null: let the JVM work it out again from TZ and /etc/localtime). */
        fun setJvmDefault(id: String?) {
            if (id == null) {
                System.clearProperty("user.timezone")
                java.util.TimeZone.setDefault(null)
            } else {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(ZoneId.of(id)))
            }
        }
    }
}
