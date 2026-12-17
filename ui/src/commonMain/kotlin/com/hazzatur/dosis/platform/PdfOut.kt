package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.hazzatur.dosis.ui.report.DocEl
import com.hazzatur.dosis.ui.report.PageSize
import com.hazzatur.dosis.ui.report.ReportLocale

/**
 * Writes the doctor report as PDF. Android: PdfWriter (android.graphics.pdf, same output as v0.4) and a PdfRenderer
 * preview of page 1. Desktop/web: none for now ([available] false; the report offers text and CSV): a common writer
 * must embed a font subset so ₂ ≥ ▲ ▼ → − and accents render, which is not built yet.
 * Actuals: PdfOut.android.kt, PdfOut.jvm.kt, PdfOut.wasmJs.kt (all R).
 */
interface PdfOut {
    /** False where this platform cannot write PDFs (the report then offers text and CSV). */
    val available: Boolean

    /** Lays out [doc] on [size] pages in [locale]'s words; the PDF file's bytes. Blocking: call off the main thread. */
    fun write(doc: List<DocEl>, locale: ReportLocale, size: PageSize, generatedAtMs: Long): ByteArray

    /** Page 1 of [pdf], [widthPx] wide, for the on-screen preview; null if it can't be drawn. [name]: the file's name. */
    fun preview(name: String, pdf: ByteArray, widthPx: Int): ImageBitmap?
}

/** For platforms without a PDF writer. */
object NoPdfOut : PdfOut {
    override val available: Boolean get() = false
    override fun write(doc: List<DocEl>, locale: ReportLocale, size: PageSize, generatedAtMs: Long): ByteArray =
        throw UnsupportedOperationException("no PDF writer on this platform")
    override fun preview(name: String, pdf: ByteArray, widthPx: Int): ImageBitmap? = null
}

@Composable
expect fun rememberPdfOut(): PdfOut
