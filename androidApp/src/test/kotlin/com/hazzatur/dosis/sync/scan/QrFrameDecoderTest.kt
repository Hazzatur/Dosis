package com.hazzatur.dosis.sync.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * [QrFrameDecoder] on synthetic luminance planes like a camera's Y plane: a QR code drawn with zxing's encoder,
 * placed off-centre on a mid-grey background, then rotated, padded (rowStride > width) or inverted. Synthetic code only.
 */
class QrFrameDecoderTest {
    private val code = "dosis1:https://sync.example.org#dsk_SyntheticToken_0123456789abcdefghijklmnopqrstuvwxyzABCDEFGH"

    private fun matrix(text: String = code): BitMatrix =
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))

    /** A [w]×[h] plane with [rowStride] bytes per row; the code is drawn at (x0, y0) with [scale] pixels per module. */
    private fun plane(m: BitMatrix, w: Int, h: Int, rowStride: Int = w, scale: Int = 4, x0: Int = 37, y0: Int = 23, dark: Int = 20, light: Int = 235): ByteArray {
        val out = ByteArray(rowStride * h) { 128.toByte() }
        for (y in 0 until h) for (x in w until rowStride) out[y * rowStride + x] = 0x55 // padding junk
        for (my in 0 until m.height) for (mx in 0 until m.width) {
            val v = (if (m[mx, my]) dark else light).toByte()
            for (dy in 0 until scale) for (dx in 0 until scale) out[(y0 + my * scale + dy) * rowStride + x0 + mx * scale + dx] = v
        }
        return out
    }

    /** Rotates a tightly packed w×h plane 90° clockwise into an h×w one. */
    private fun rotate90(src: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[x * h + (h - 1 - y)] = src[y * w + x]
        return out
    }

    @Test fun decodesAnUprightCode() {
        assertEquals(code, QrFrameDecoder().decode(plane(matrix(), 640, 480), 640, 640, 480))
    }

    @Test fun decodesARotatedCode() {
        val w = 640
        val h = 480
        val rotated = rotate90(plane(matrix(), w, h), w, h)
        assertEquals(code, QrFrameDecoder().decode(rotated, h, h, w))
    }

    @Test fun decodesWithRowPadding() {
        val w = 640
        val h = 480
        val stride = 704
        val data = plane(matrix(), w, h, rowStride = stride)
        assertEquals(code, QrFrameDecoder().decode(data, stride, w, h))
        // Camera buffers often end after the last row's pixels, without its padding.
        val short = data.copyOf(stride * (h - 1) + w)
        assertEquals(code, QrFrameDecoder().decode(short, stride, w, h))
    }

    @Test fun decodesAnInvertedCode() {
        // Light modules on a dark background (a dark terminal).
        val data = plane(matrix(), 640, 480, dark = 235, light = 20)
        assertEquals(code, QrFrameDecoder().decode(data, 640, 640, 480))
    }

    @Test fun oneDecoderHandlesManyFrames() {
        val d = QrFrameDecoder()
        assertNull(d.decode(ByteArray(640 * 480) { 128.toByte() }, 640, 640, 480))
        assertEquals(code, d.decode(plane(matrix(), 640, 480), 640, 640, 480))
        assertEquals("WIFI:S:x;;", d.decode(plane(matrix("WIFI:S:x;;"), 640, 480), 640, 640, 480))
    }

    @Test fun badGeometryIsNoCode() {
        assertNull(QrFrameDecoder().decode(ByteArray(10), 4, 8, 2))
        assertNull(QrFrameDecoder().decode(ByteArray(0), 0, 0, 0))
    }

    @Test fun copyLumaReusesTheArray() {
        val src = ByteArray(30) { it.toByte() }
        val reuse = ByteArray(32)
        val out = QrFrameDecoder.copyLuma(ByteBuffer.wrap(src), 8, 4, reuse)
        assertSame(reuse, out)
        assertContentEquals(src, out.copyOf(30))
        val fresh = QrFrameDecoder.copyLuma(ByteBuffer.wrap(src), 10, 3, reuse)
        assertEquals(30, fresh.size)
        assertContentEquals(src, fresh)
    }
}
