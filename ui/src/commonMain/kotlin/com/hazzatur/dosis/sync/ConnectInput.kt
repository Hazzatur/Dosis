package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.sync.SyncUrl

/**
 * Pure rules for the two fields of the connect dialog (unit-tested; no Android classes).
 *
 * A connect code (`url#token`, `dosis1:…`, `dosis://connect?…`) is split into the two fields only when
 * it arrives in ONE edit that inserts at least 2 characters (a paste), or when the user taps Next.
 * Typing it character by character never splits early: `https://host#t` is already a valid code after
 * the first token character. Nothing here ever contacts the server; the dialog tests the connection
 * only when the user taps Next.
 */
object ConnectInput {
    /** How many characters one edit from [old] to [new] inserted (the part between the shared prefix and suffix). */
    fun insertedCount(old: String, new: String): Int {
        val max = minOf(old.length, new.length)
        var prefix = 0
        while (prefix < max && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < max - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
        return new.length - prefix - suffix
    }

    /** The (url, token) of a connect code pasted into a field (edit [old] → [new]), or null for typing. */
    fun pastedCode(old: String, new: String): Pair<String, String>? =
        if (insertedCount(old, new) >= 2) SyncUrl.parseConnectString(new) else null

    /**
     * What Next tests and connects with: a connect code in the address field (or the token field) wins.
     * v0.8: every whitespace character in the token is dropped. Tokens are base64url and never contain any, and
     * "Show connect code" shows the token in groups of 4, so people type spaces between the groups; a token with
     * spaces would fail authentication, and failed attempts are rate-limited per IP (the whole home network).
     */
    fun resolve(url: String, token: String): Pair<String, String> =
        code(url) ?: code(token) ?: (url.trim() to cleanToken(token))

    /** Next is enabled when both fields are filled, or when one field holds a whole connect code. */
    fun canProceed(url: String, token: String): Boolean =
        (url.isNotBlank() && token.isNotBlank()) || code(url) != null || code(token) != null

    /** [token] without any whitespace (spaces, tabs, line breaks, also between the groups of 4). */
    fun cleanToken(token: String): String = token.filterNot(Char::isWhitespace)

    /** A connect code, also when its token part (after the first `#`) was typed with spaces. */
    private fun code(s: String): Pair<String, String>? = SyncUrl.parseConnectString(s) ?: s.indexOf('#').takeIf { it > 0 }?.let { i ->
        SyncUrl.parseConnectString(s.substring(0, i + 1) + cleanToken(s.substring(i + 1)))
    }
}
