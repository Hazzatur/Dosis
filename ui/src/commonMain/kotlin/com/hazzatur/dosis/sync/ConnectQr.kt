package com.hazzatur.dosis.sync

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.QRCodeProcessor

/**
 * The connect code of this device as a QR code, for Settings → Show connect code (v0.8).
 *
 * Only qrcode-kotlin's ENCODER is used (its module matrix); drawing is a Compose [Canvas], never the library's
 * renderers (on the jvm they use java.awt, which would crash on Android: redteam M3). Same code and QR settings as the
 * server's `gen-token --qr` (TerminalQr: `dosis1:<url>#<token>`, ECL MEDIUM, 4-module quiet zone), so the Android
 * scanner reads both the same way.
 *
 * The code is a secret: nothing here logs, stores or puts it in an exception.
 */
object ConnectQr {
    /** Quiet zone around the code, in modules (the QR spec minimum). */
    const val QUIET_ZONE = 4

    /** The Android scanner rejects longer codes (ScannedCode / TerminalQr.MAX_CODE_LENGTH). */
    const val MAX_CODE_LENGTH = 1024

    /** `dosis1:<url>#<token>`, exactly like the server's `TerminalQr.connectString`. */
    fun connectString(url: String, token: String): String = "dosis1:$url#$token"

    /** True when the Android scanner would accept [code]: `dosis1:`, printable ASCII 0x21..0x7E, ≤ 1024 characters. */
    fun scannable(code: String): Boolean =
        code.startsWith("dosis1:") && code.length <= MAX_CODE_LENGTH && code.all { it.code in 0x21..0x7E }

    /**
     * The QR modules of [text] with [QUIET_ZONE] light modules on every side (true = dark), or null when it can't be
     * encoded. Never throws.
     */
    fun modules(text: String): Array<BooleanArray>? = try {
        val raw = QRCodeProcessor(text, ErrorCorrectionLevel.MEDIUM).encode()
        val n = raw.size
        val size = n + 2 * QUIET_ZONE
        Array(size) { y ->
            BooleanArray(size) { x ->
                val r = y - QUIET_ZONE
                val c = x - QUIET_ZONE
                r in 0 until n && c in 0 until n && raw[r][c].dark
            }
        }
    } catch (_: Throwable) {
        null // no message: it could echo the code
    }
}

/**
 * Draws [modules] (quiet zone included) black on white in its own white, square-cornered [Surface], whatever the theme
 * (dark, OLED): literal colours, no alpha, tint or clip (advice-ux 15, redteam L6). Module edges are snapped to whole
 * pixels so no grey seams appear between them. As wide as the dialog allows, at most 320 dp, at least 240 dp when it
 * fits. [description] is the accessibility text (the host only, never the token).
 */
@Composable
fun ConnectQrImage(modules: Array<BooleanArray>, description: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color.White,
        contentColor = Color.Black,
        shape = RectangleShape,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.widthIn(min = 240.dp, max = 320.dp).fillMaxWidth().aspectRatio(1f),
    ) {
        Canvas(
            Modifier.fillMaxSize().clearAndSetSemantics {
                contentDescription = description
                role = Role.Image
            },
        ) {
            drawRect(Color.White)
            val n = modules.size
            if (n == 0) return@Canvas
            val side = minOf(size.width, size.height)
            val whole = (side / n).toInt()
            // Whole-pixel cells when the canvas is big enough; fractional only on a tiny canvas.
            val cell = if (whole >= 1) whole.toFloat() else side / n
            val left = ((size.width - cell * n) / 2f).let { if (whole >= 1) it.toInt().toFloat() else it }
            val top = ((size.height - cell * n) / 2f).let { if (whole >= 1) it.toInt().toFloat() else it }
            for (y in 0 until n) {
                val row = modules[y]
                var x = 0
                while (x < n) {
                    if (!row[x]) { x++; continue }
                    val start = x
                    while (x < n && row[x]) x++
                    drawRect(Color.Black, Offset(left + start * cell, top + y * cell), Size((x - start) * cell, cell))
                }
            }
        }
    }
}
