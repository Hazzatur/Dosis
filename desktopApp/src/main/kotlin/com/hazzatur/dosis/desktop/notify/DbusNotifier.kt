package com.hazzatur.dosis.desktop.notify

import com.hazzatur.dosis.desktop.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/**
 * `org.freedesktop.Notifications` (Desktop Notifications Specification 1.2) as dbus-java sees it. Kotlin interfaces
 * exported to or imported from D-Bus need [JvmSuppressWildcards]: `List<String>` must stay `List<String>` in the
 * bytecode signature, not `List<? extends String>`, or dbus-java can't map the type.
 */
@DBusInterfaceName("org.freedesktop.Notifications")
@JvmSuppressWildcards
@Suppress("FunctionName")
interface FdoNotifications : DBusInterface {
    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int,
    ): UInt32

    fun CloseNotification(id: UInt32)

    fun GetCapabilities(): List<String>

    class NotificationClosed(path: String, val id: UInt32, val reason: UInt32) : DBusSignal(path, id, reason)

    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)

    companion object {
        const val BUS = "org.freedesktop.Notifications"
        const val PATH = "/org/freedesktop/Notifications"
    }
}

/**
 * Notifications over the session bus with dbus-java's native unix-socket transport. That transport can't use
 * abstract sockets: an `unix:abstract=` address (or none, or a bus where nobody owns the name) counts as "no daemon".
 * The connection is opened lazily and re-opened after a failure (the service can start after Dosis).
 */
class DbusNotifier(
    /** The bus address; the session bus's by default. */
    private val address: () -> String? = { System.getenv("DBUS_SESSION_BUS_ADDRESS") },
    /** app_icon: a file:// URI or an icon name. */
    private val appIcon: String = "",
    private val callTimeoutMs: Long = 5_000,
) : Notifier {
    private val lock = Any()
    private var conn: DBusConnection? = null
    private var remote: FdoNotifications? = null
    private var props: Properties? = null
    private var handlers: List<AutoCloseable> = emptyList()

    @Volatile
    private var listener: NotifierListener? = null

    override fun setListener(listener: NotifierListener) {
        this.listener = listener
    }

    /** Opens (or reuses) the connection; null + a code when there is no usable bus. Blocking. */
    private fun connect(): Pair<FdoNotifications?, String?> = synchronized(lock) {
        val c = conn
        if (c != null && c.isConnected && remote != null) return remote to null
        disconnectLocked()
        val addr = pickAddress(address()) ?: return null to (if (address().orEmpty().contains("abstract=")) "dbus_abstract" else "dbus_no_address")
        try {
            val nc = DBusConnectionBuilder.forAddress(addr).withShared(false).build()
            val r = nc.getRemoteObject(FdoNotifications.BUS, FdoNotifications.PATH, FdoNotifications::class.java)
            val p = nc.getRemoteObject(FdoNotifications.BUS, FdoNotifications.PATH, Properties::class.java)
            handlers = listOf(
                nc.addSigHandler(FdoNotifications.ActionInvoked::class.java) { s ->
                    runCatching { listener?.onAction(s.id.toInt(), s.actionKey) }.onFailure { Log.w("notify_action_handler", it::class) }
                },
                nc.addSigHandler(FdoNotifications.NotificationClosed::class.java) { s ->
                    runCatching { listener?.onClosed(s.id.toInt(), s.reason.toInt()) }.onFailure { Log.w("notify_closed_handler", it::class) }
                },
            )
            conn = nc
            remote = r
            props = p
            r to null
        } catch (e: Throwable) {
            Log.w("dbus_connect_failed", e::class)
            disconnectLocked()
            null to "dbus_connect_failed"
        }
    }

    private fun disconnectLocked() {
        handlers.forEach { runCatching { it.close() } }
        handlers = emptyList()
        runCatching { conn?.disconnect() }
        conn = null
        remote = null
        props = null
    }

    private suspend fun <T> blocking(block: () -> T): T? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(callTimeoutMs) { runInterruptible(block) }
    }

    override suspend fun caps(): NotifierCaps = try {
        blocking {
            val (r, code) = connect()
            if (r == null) return@blocking NotifierCaps.none(code ?: "dbus_no_daemon")
            val caps = try {
                r.GetCapabilities()
            } catch (e: Throwable) {
                Log.w("dbus_no_notification_service", e::class)
                synchronized(lock) { disconnectLocked() }
                return@blocking NotifierCaps.none("dbus_no_notification_service")
            }
            val inhibited = runCatching { props?.Get<Any>(FdoNotifications.BUS, "Inhibited") as? Boolean }.getOrNull() ?: false
            NotifierCaps(daemon = true, actions = "actions" in caps, inhibited = inhibited)
        } ?: NotifierCaps.none("dbus_timeout")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w("dbus_caps_failed", e::class)
        NotifierCaps.none("dbus_caps_failed")
    }

    override suspend fun show(notice: DesktopNotice, replacesId: Int): Int? = try {
        blocking {
            val r = connect().first ?: return@blocking null
            val actions = notice.actions.flatMap { listOf(it.first, it.second) }
            val hints = buildMap<String, Variant<*>> {
                put("urgency", Variant(2.toByte()))
                put("resident", Variant(true))
                put("desktop-entry", Variant("dosis"))
                put("category", Variant("x-dosis.reminder"))
                if (notice.soundHint) put("sound-name", Variant("alarm-clock-elapsed"))
                if (notice.suppressSound) put("suppress-sound", Variant(true))
            }
            r.Notify("Dosis", UInt32(replacesId.toLong().coerceAtLeast(0)), appIcon, notice.summary, notice.body, actions, hints, 0).toInt()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w("notify_failed", e::class)
        synchronized(lock) { disconnectLocked() }
        null
    }

    override suspend fun close(id: Int) {
        if (id <= 0) return
        try {
            blocking { connect().first?.CloseNotification(UInt32(id.toLong())) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w("notify_close_failed", e::class)
        }
    }

    override fun shutdown() {
        synchronized(lock) { disconnectLocked() }
    }

    companion object {
        /** The first `unix:path=` entry of a D-Bus address list; null when there is none (abstract sockets, tcp). */
        fun pickAddress(raw: String?): String? =
            raw?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("unix:path=") }
    }
}

private suspend fun <T> runInterruptible(block: () -> T): T = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { block() }
