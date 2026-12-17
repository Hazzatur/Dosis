package com.hazzatur.dosis.desktop.notify

/** What the desktop's notification service can do right now (it can come and go while Dosis runs). */
data class NotifierCaps(
    /** False: no notification service (no session bus, abstract socket, nobody owns the name, any failure). */
    val daemon: Boolean,
    /** The service shows action buttons (Take all / Snooze). */
    val actions: Boolean,
    /** Do Not Disturb: notifications are hidden. Dosis then shows no names, plays no sound loop, raises nothing. */
    val inhibited: Boolean,
    /** Why [daemon] is false: a short code for the log ("dbus_no_address", "dbus_abstract", "dbus_call_failed"). */
    val code: String? = null,
) {
    companion object {
        fun none(code: String) = NotifierCaps(daemon = false, actions = false, inhibited = false, code = code)
    }
}

/** One notification. Built by the engine; the text already follows the names/Inhibited rules. */
data class DesktopNotice(
    val summary: String,
    val body: String,
    /** Action key to label; "default" is the click on the notification itself. Empty when the service has none. */
    val actions: List<Pair<String, String>>,
    /** Ask the service to play its own alarm sound (when Dosis could not start one). */
    val soundHint: Boolean,
    /** Dosis plays its own sound: ask the service not to add another. */
    val suppressSound: Boolean,
)

interface NotifierListener {
    fun onAction(id: Int, key: String)

    /** [reason]: 1 expired, 2 dismissed by the user, 3 closed by a CloseNotification call, 4 other. */
    fun onClosed(id: Int, reason: Int)
}

/** The desktop notification service. Every method is safe: failures return null / a "no daemon" [NotifierCaps]. */
interface Notifier {
    suspend fun caps(): NotifierCaps

    /** Shows [notice], replacing notification [replacesId] (0 = a new one). The id, or null if it was not shown. */
    suspend fun show(notice: DesktopNotice, replacesId: Int): Int?

    suspend fun close(id: Int)

    fun setListener(listener: NotifierListener)

    fun shutdown()

    companion object {
        const val ACTION_DEFAULT = "default"
        const val ACTION_TAKE = "take"
        const val ACTION_SNOOZE = "snooze"
        const val CLOSED_DISMISSED = 2
    }
}
