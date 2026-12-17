package com.hazzatur.dosis.sync

import com.hazzatur.dosis.sync.scan.QrFrameDecoder
import com.hazzatur.dosis.sync.scan.ScannedCode
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * v0.8 Show connect code on Android (redteam M3): the QR matrix comes from qrcode-kotlin's ANDROID artifact through
 * `:ui`'s ConnectQr (encoder only, no renderer, so no java.awt and no android.graphics), and this app's own scanner path
 * (QrFrameDecoder + ScannedCode) reads it back. Synthetic, fake-looking codes only.
 */
class ConnectQrAndroidTest {
    private val url = "https://dosis.example.invalid"
    private val token = "dsk_TEST" + "0123456789abcdefABCDEF-_".repeat(2).take(39)
    private val longToken = "dsk_TEST" + "fakeToken-_0123456789".repeat(30).take(504)

    /** The matrix drawn into a camera-like luminance plane: [scale] px per module, offset on a grey background. */
    private fun plane(m: Array<BooleanArray>, w: Int, h: Int, scale: Int): ByteArray {
        val out = ByteArray(w * h) { 128.toByte() }
        for (y in m.indices) for (x in m.indices) {
            val v = (if (m[y][x]) 16 else 240).toByte()
            for (dy in 0 until scale) for (dx in 0 until scale) out[(11 + y * scale + dy) * w + 17 + x * scale + dx] = v
        }
        return out
    }

    @Test fun matrixBuildsOnAndroidAndTheScannerReadsIt() {
        for (t in listOf(token, longToken)) {
            val code = ConnectQr.connectString(url, t)
            val m = assertNotNull(ConnectQr.modules(code), "encoded")
            val scale = 4
            val side = m.size * scale + 40
            val read = QrFrameDecoder().decode(plane(m, side, side, scale), side, side, side)
            assertEquals(code, read)
            assertEquals(code, ScannedCode.accept(read), "the scanner's filter accepts it")
        }
    }

    /** M3: the Android build resolves qrcode-kotlin's Android artifact, not the jvm one (whose renderer is java.awt). */
    @Test fun androidArtifactIsTheOneResolved() {
        assertNotNull(runCatching { Class.forName("qrcode.render.graphics.BitmapGraphics") }.getOrNull(), "android artifact")
        assertNull(runCatching { Class.forName("qrcode.render.JvmQRCodeGraphicsFactory") }.getOrNull(), "no jvm (java.awt) artifact")
    }
}
