package com.hazzatur.dosis.sync.scan

import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX analyzer (one single-thread executor): Y plane → [QrFrameDecoder] → [ScannedCode.accept].
 * Callbacks run on the main thread. [onAccepted] fires at most once; [onNotDosis] fires when a QR code that isn't a
 * Dosis connect code is seen, at most once every 3 s. Frames stay in memory (one reused array) and are never stored,
 * sent or logged; neither is the decoded text.
 */
class QrAnalyzer(
    private val onFirstFrame: () -> Unit,
    private val onNotDosis: () -> Unit,
    private val onAccepted: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val decoder = QrFrameDecoder()
    private val main = Handler(Looper.getMainLooper())
    private val done = AtomicBoolean(false)
    private var firstFrame = true
    private var lastNotDosisAt = 0L
    private var luma: ByteArray? = null

    override fun analyze(image: ImageProxy) {
        try {
            if (done.get()) return
            if (firstFrame) {
                firstFrame = false
                main.post(onFirstFrame)
            }
            val plane = image.planes.firstOrNull() ?: return
            val data = QrFrameDecoder.copyLuma(plane.buffer, plane.rowStride, image.height, luma).also { luma = it }
            val text = decoder.decode(data, plane.rowStride, image.width, image.height) ?: return
            val code = ScannedCode.accept(text)
            if (code != null) {
                if (done.compareAndSet(false, true)) main.post { onAccepted(code) }
            } else {
                val now = System.currentTimeMillis()
                if (now - lastNotDosisAt >= 3_000L || now < lastNotDosisAt) {
                    lastNotDosisAt = now
                    main.post(onNotDosis)
                }
            }
        } catch (_: RuntimeException) {
            // A bad frame is skipped; nothing is logged (the frame may hold the code).
        } finally {
            image.close()
        }
    }

    /** Stops delivering results (called when the scanner closes). */
    fun stop() {
        done.set(true)
        main.removeCallbacksAndMessages(null)
    }
}
