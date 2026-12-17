package com.hazzatur.dosis.desktop

import kotlin.reflect.KClass

/**
 * The desktop app's only log. stderr ends up in the journal when Dosis starts at login, so it gets the same hygiene
 * as a log file: a short code and, at most, an exception's CLASS name. Never a message (it can quote a file or a
 * medicine), never names, doses, notes, tokens or URLs. Every other file logs through here (LogHygieneTest).
 */
object Log {
    /** Where lines go; tests swap it. */
    @Volatile
    var sink: (String) -> Unit = { System.err.println(it) }

    /** [cause]: the exception's class only, so a message can't be logged even by mistake. */
    fun w(code: String, cause: KClass<out Throwable>? = null) {
        val line = if (cause == null) "dosis: $code" else "dosis: $code (${cause.java.simpleName})"
        runCatching { sink(line) }
    }
}
