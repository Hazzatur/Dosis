package com.hazzatur.dosis.sync.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer

/**
 * Finds a QR code in one camera frame's luminance (Y) plane with zxing core. No Android classes (unit-tested on the JVM).
 *
 * QR detection is rotation-invariant, so frames are never rotated. Light-on-dark codes (dark terminals) are retried on
 * the inverted plane. Not thread-safe: one instance per analysis thread. Never logs anything.
 */
class QrFrameDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }

    /**
     * The text of a QR code in [luma] (row-major, [rowStride] bytes per row, at least [width] of them used), or null.
     * [luma] may be shorter than `rowStride * height` by the padding of the last row.
     */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width) return null
        // PlanarYUVLuminanceSource reads dataWidth * dataHeight bytes at most; pad a short last row.
        val data = if (luma.size >= rowStride * height) luma else luma.copyOf(rowStride * height)
        val source = PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
        return tryDecode(source) ?: tryDecode(source.invert())
    }

    private fun tryDecode(source: LuminanceSource): String? = try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    } catch (_: RuntimeException) {
        // zxing can throw on odd frames (e.g. ArrayIndexOutOfBounds); a bad frame is just "no code".
        null
    } finally {
        reader.reset()
    }

    companion object {
        /**
         * Copies a Y plane [buffer] (starting at its position) into [reuse] when it is big enough, else into a new
         * array of `rowStride * height` bytes. Returns the array; bytes past the buffer's end are left as they were.
         */
        fun copyLuma(buffer: ByteBuffer, rowStride: Int, height: Int, reuse: ByteArray?): ByteArray {
            val size = rowStride * height
            val out = if (reuse != null && reuse.size == size) reuse else ByteArray(size)
            val src = buffer.duplicate()
            src.get(out, 0, minOf(src.remaining(), size))
            return out
        }
    }
}
