package com.hazzatur.dosis.desktop

import com.hazzatur.dosis.desktop.notify.FdoNotifications
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * A private dbus-daemon for tests: a config WITHOUT service dirs (nothing can be activated), listening on a path
 * socket under /tmp/claude-<uid>/ (a sun_path must stay under 108 bytes). Never the session bus.
 */
class PrivateBus : AutoCloseable {
    val dir: Path
    private val process: Process
    val address: String

    init {
        val uid = runCatching { (Files.getAttribute(Paths.get(System.getProperty("user.home")), "unix:uid") as Int) }.getOrDefault(0)
        val base = Files.createDirectories(Paths.get("/tmp/claude-$uid"))
        dir = Files.createTempDirectory(base, "dbus")
        val socket = dir.resolve("bus")
        val config = dir.resolve("bus.conf")
        Files.writeString(
            config,
            """
            <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <busconfig>
              <type>session</type>
              <listen>unix:path=$socket</listen>
              <auth>EXTERNAL</auth>
              <policy context="default">
                <allow send_destination="*" eavesdrop="true"/>
                <allow eavesdrop="true"/>
                <allow own="*"/>
              </policy>
            </busconfig>
            """.trimIndent(),
        )
        process = ProcessBuilder("dbus-daemon", "--config-file=$config", "--nofork", "--print-address")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        address = process.inputStream.bufferedReader().readLine()?.trim() ?: error("dbus-daemon gave no address")
    }

    override fun close() {
        process.destroy()
        process.waitFor(5, TimeUnit.SECONDS)
        dir.toFile().deleteRecursively()
    }

    companion object {
        fun available(): Boolean = System.getenv("PATH").orEmpty().split(':').any { File(it, "dbus-daemon").canExecute() }
    }
}

/** A fake `org.freedesktop.Notifications` service exported on [bus]: records every call, can emit signals. */
class FakeNotificationServer(bus: PrivateBus, var capabilities: List<String> = listOf("actions", "body", "persistence")) :
    FdoNotifications, Properties, AutoCloseable {

    data class Call(
        val appName: String, val replacesId: Long, val appIcon: String, val summary: String, val body: String,
        val actions: List<String>, val hints: Map<String, Any?>, val expireTimeout: Int, val id: Int,
    )

    val calls = CopyOnWriteArrayList<Call>()
    val closes = CopyOnWriteArrayList<Int>()
    @Volatile var inhibited = false
    private var nextId = 0
    private val conn: DBusConnection = DBusConnectionBuilder.forAddress(bus.address).withShared(false).build()

    init {
        conn.requestBusName(FdoNotifications.BUS)
        conn.exportObject(FdoNotifications.PATH, this)
    }

    override fun getObjectPath(): String = FdoNotifications.PATH

    override fun Notify(
        appName: String, replacesId: UInt32, appIcon: String, summary: String, body: String,
        actions: List<String>, hints: Map<String, Variant<*>>, expireTimeout: Int,
    ): UInt32 {
        val id = if (replacesId.toInt() != 0) replacesId.toInt() else synchronized(this) { ++nextId }
        calls += Call(appName, replacesId.toLong(), appIcon, summary, body, actions, hints.mapValues { it.value.value }, expireTimeout, id)
        return UInt32(id.toLong())
    }

    override fun CloseNotification(id: UInt32) {
        closes += id.toInt()
        emitClosed(id.toInt(), 3)
    }

    override fun GetCapabilities(): List<String> = capabilities

    fun emitAction(id: Int, key: String) =
        conn.sendMessage(FdoNotifications.ActionInvoked(FdoNotifications.PATH, UInt32(id.toLong()), key))

    fun emitClosed(id: Int, reason: Int) =
        conn.sendMessage(FdoNotifications.NotificationClosed(FdoNotifications.PATH, UInt32(id.toLong()), UInt32(reason.toLong())))

    @Suppress("UNCHECKED_CAST")
    override fun <A : Any?> Get(interfaceName: String, propertyName: String): A = when (propertyName) {
        "Inhibited" -> inhibited as A
        else -> throw org.freedesktop.dbus.exceptions.DBusExecutionException("no such property")
    }

    override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {}

    override fun GetAll(interfaceName: String): Map<String, Variant<*>> = mapOf("Inhibited" to Variant(inhibited))

    override fun close() {
        runCatching { conn.disconnect() }
    }
}
