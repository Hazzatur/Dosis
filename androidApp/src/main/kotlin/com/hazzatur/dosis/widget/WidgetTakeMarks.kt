package com.hazzatur.dosis.widget

import android.content.Context
import androidx.core.content.edit

/**
 * What the widget remembers about its own Take taps, in a small private SharedPreferences file (not in cloud backup
 * or device transfer: `data_extraction_rules.xml` excludes the sharedpref domain). Only wall-clock times and dose
 * ids, never names. Display-only: nothing here changes a dose.
 * - [Logged]: the last successful widget Take ("Logged at 8:02" for 30 min, while those doses are still TAKEN);
 * - [refusedAtMs]: the last tap that wrote nothing ("Not logged. Open Dosis.").
 * Never throws: on any error it reads as "nothing to show".
 */
internal object WidgetTakeMarks {
    private const val FILE = "widget_take"
    private const val LOGGED_AT = "logged_at"
    private const val LOGGED_IDS = "logged_ids"
    private const val REFUSED_AT = "refused_at"

    data class Logged(val atMs: Long, val ids: List<String>)
    data class Marks(val logged: Logged?, val refusedAtMs: Long?)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context): Marks = runCatching {
        val p = prefs(context)
        val ids = p.getString(LOGGED_IDS, null)?.let(TakeParams::splitIds).orEmpty()
        val logged = if (p.contains(LOGGED_AT) && ids.isNotEmpty()) Logged(p.getLong(LOGGED_AT, 0), ids) else null
        Marks(logged, if (p.contains(REFUSED_AT)) p.getLong(REFUSED_AT, 0) else null)
    }.getOrDefault(Marks(null, null))

    /** A widget Take wrote [ids] at [atMs]: show "Logged at", forget any earlier refusal. */
    fun setLogged(context: Context, atMs: Long, ids: List<String>) {
        runCatching {
            prefs(context).edit(commit = true) {
                putLong(LOGGED_AT, atMs)
                putString(LOGGED_IDS, TakeParams.joinIds(ids))
                remove(REFUSED_AT)
            }
        }
    }

    /** A tap wrote nothing: show "Not logged. Open Dosis." (the "Logged at" line of an earlier take stays valid). */
    fun setRefused(context: Context, atMs: Long) {
        runCatching { prefs(context).edit(commit = true) { putLong(REFUSED_AT, atMs) } }
    }
}
