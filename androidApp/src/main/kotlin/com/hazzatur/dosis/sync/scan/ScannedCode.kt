package com.hazzatur.dosis.sync.scan

import com.hazzatur.dosis.shared.sync.SyncUrl

/**
 * What the scanner accepts from a QR code (redteam H3). Only `dosis1:http(s)://…#token` text, at most [MAX_LENGTH]
 * characters, every one printable ASCII 0x21–0x7E (no spaces, controls, or Unicode such as U+202E that could spoof the
 * address). Anything else is "not a Dosis connect code" and scanning continues. An accepted code only fills the two
 * fields of the connect dialog: the user still taps Next, which tests the server with the normal URL rules
 * (`SyncUrl.normalize`, https only in release builds) and shows the confirm step.
 */
object ScannedCode {
    const val PREFIX = "dosis1:"
    const val MAX_LENGTH = 1024

    /** [text] when it is a Dosis connect code the scanner may hand to the connect dialog, else null. */
    fun accept(text: String?): String? {
        if (text == null || text.length > MAX_LENGTH || !text.startsWith(PREFIX)) return null
        if (text.any { it.code !in 0x21..0x7E }) return null
        val body = text.substring(PREFIX.length)
        if (!body.startsWith("https://", ignoreCase = true) && !body.startsWith("http://", ignoreCase = true)) return null
        return if (SyncUrl.parseConnectString(text) != null) text else null
    }
}
