package com.hazzatur.dosis.server

import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.QRCodeProcessor
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * `gen-token --qr URL`: the connect code `dosis1:<normalized url>#<token>` as a QR code made of
 * half-block characters, for the Android app's scanner.
 *
 * The URL rules match the app's `SyncUrl.normalize` (shared module; the server doesn't depend on it):
 * https, or plain http only for the hosts a debug build may reach. The whole code must also pass the
 * scanner's filter (`dosis1:`, at most 1024 printable ASCII characters).
 */
object TerminalQr {
    const val URL_ERROR =
        "error: --qr needs https://host[:port][/path] (plain http only for localhost, 127.0.0.1 or 10.0.2.2, " +
            "which only debug builds of the app accept)"
    const val NO_TTY_ERROR =
        "error: --qr needs an interactive terminal. With a container: " +
            "podman run --rm -it --log-driver=none IMAGE gen-token --qr URL [USER]"
    const val SCAN_TEXT =
        "Scan this in Dosis: Settings → Data → Connect… → Scan QR code. It is the key to this user's data: " +
            "don't let anyone photograph it. When done, clear this terminal and its scrollback."
    const val HTTP_NOTE =
        "note: plain http works only with debug builds of the app; release builds need https."

    /** Hosts a debug build of the app may reach over plain http (`SyncUrl.DEBUG_CLEARTEXT_HOSTS`). */
    val DEBUG_CLEARTEXT_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    /** Quiet zone around the code, in modules (the QR spec minimum). */
    const val QUIET_ZONE = 4

    /** The app's scanner rejects anything longer. */
    const val MAX_CODE_LENGTH = 1024

    /** Black text on a white background: 47 = white, 107 = bright white where supported (it overrides 47). */
    const val ANSI_ON = "\u001b[30;47;107m"
    const val ANSI_OFF = "\u001b[0m"

    data class ServerUrl(val url: String, val https: Boolean)

    /** Normalizes [input] like the app does, or returns null when the app would refuse it. */
    fun normalizeUrl(input: String): ServerUrl? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() || it.code < 0x20 }) return null
        val schemeEnd = s.indexOf("://")
        val scheme: String
        val rest: String
        if (schemeEnd >= 0) {
            scheme = s.substring(0, schemeEnd).lowercase()
            rest = s.substring(schemeEnd + 3)
        } else {
            val colon = s.indexOf(':')
            val slash = s.indexOf('/')
            if (colon > 0 && (slash < 0 || colon < slash) &&
                !s.substring(colon + 1).takeWhile { it != '/' }.all { it.isDigit() }
            ) {
                return null
            }
            scheme = "https"
            rest = s
        }
        if (scheme != "https" && scheme != "http") return null
        if ('?' in rest || '#' in rest) return null

        val authorityEnd = rest.indexOf('/').let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        var path = rest.substring(authorityEnd)
        if ('@' in authority || authority.isEmpty()) return null

        val host: String
        val portText: String?
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            host = authority.substring(0, close + 1).lowercase()
            val after = authority.substring(close + 1)
            portText = when {
                after.isEmpty() -> null
                after.startsWith(":") -> after.substring(1)
                else -> return null
            }
            val inner = host.substring(1, host.length - 1)
            if (inner.isEmpty() || !inner.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) return null
        } else {
            val colon = authority.indexOf(':')
            host = (if (colon < 0) authority else authority.substring(0, colon)).lowercase().trimEnd('.')
            portText = if (colon < 0) null else authority.substring(colon + 1)
            if (!validHostname(host)) return null
        }
        val portSuffix = when (portText) {
            null -> ""
            else -> {
                val p = portText.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isDigit) }?.toInt()
                if (p == null || p !in 1..65535) return null
                ":$p"
            }
        }

        path = path.trimEnd('/')
        if (path.contains("//") || path.split('/').any { it == ".." || it == "." }) return null

        val https = scheme == "https"
        if (!https && host !in DEBUG_CLEARTEXT_HOSTS) return null
        return ServerUrl("$scheme://$host$portSuffix$path", https)
    }

    private fun validHostname(h: String): Boolean {
        if (h.isEmpty() || h.length > 253) return false
        return h.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 && !label.startsWith('-') && !label.endsWith('-') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        }
    }

    fun connectString(url: String, token: String): String = "dosis1:$url#$token"

    /** True when the app's scanner would accept [code]: printable ASCII 0x21..0x7E, at most 1024 characters. */
    fun scannable(code: String): Boolean =
        code.startsWith("dosis1:") && code.length <= MAX_CODE_LENGTH && code.all { it.code in 0x21..0x7E }

    /** The QR modules of [text] (ECL MEDIUM, byte mode), [QUIET_ZONE] light modules on every side; true = dark. */
    fun modules(text: String): Array<BooleanArray> {
        val raw = QRCodeProcessor(text, ErrorCorrectionLevel.MEDIUM).encode()
        val n = raw.size
        val size = n + 2 * QUIET_ZONE
        return Array(size) { y ->
            BooleanArray(size) { x ->
                val r = y - QUIET_ZONE
                val c = x - QUIET_ZONE
                r in 0 until n && c in 0 until n && raw[r][c].dark
            }
        }
    }

    /**
     * [text] as a QR code: one character per module column and two module rows per line, using
     * ' ' / '▀' / '▄' / '█' in black on a white background. The colours are explicit, so the code has
     * the same polarity on dark and light terminals. Every line ends with a colour reset.
     */
    fun render(text: String): String {
        val m = modules(text)
        val sb = StringBuilder()
        for (y in m.indices step 2) {
            sb.append(ANSI_ON)
            for (x in m[y].indices) {
                val top = m[y][x]
                val bottom = y + 1 < m.size && m[y + 1][x]
                sb.append(
                    when {
                        top && bottom -> '█'
                        top -> '▀'
                        bottom -> '▄'
                        else -> ' '
                    },
                )
            }
            sb.append(ANSI_OFF).append('\n')
        }
        return sb.toString()
    }

    /**
     * stderr as UTF-8 whatever the locale: under LC_ALL=C the JVM's System.err is ASCII and would
     * print the block characters as '?'.
     */
    fun utf8Stderr(): PrintStream = PrintStream(FileOutputStream(FileDescriptor.err), true, Charsets.UTF_8)

    /**
     * True when stdin and stderr are terminals (stdout may be redirected: it carries only the token).
     * Linux: checks where fds 0 and 2 point; elsewhere falls back to [System.console].
     */
    fun isInteractiveTerminal(): Boolean {
        if (Files.isDirectory(Path.of("/proc/self/fd"))) return isTty(0) && isTty(2)
        val console = System.console() ?: return false
        // JDK 22+ returns a console even when redirected; Console.isTerminal() tells the truth there.
        return runCatching { console.javaClass.getMethod("isTerminal").invoke(console) as Boolean }.getOrDefault(true)
    }

    private fun isTty(fd: Int): Boolean {
        val target = runCatching { Files.readSymbolicLink(Path.of("/proc/self/fd/$fd")).toString() }.getOrNull()
            ?: return false
        return target.startsWith("/dev/pts/") || target.startsWith("/dev/tty")
    }
}
