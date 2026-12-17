package com.hazzatur.dosis.platform

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.hazzatur.dosis.ui.report.DocEl
import com.hazzatur.dosis.ui.report.PageSize
import com.hazzatur.dosis.ui.report.PdfWriter
import com.hazzatur.dosis.ui.report.ReportFiles
import com.hazzatur.dosis.ui.report.ReportLocale
import java.io.ByteArrayOutputStream

// Owner: R. v0.4's PdfWriter (PdfDocument + StaticLayout) and PdfRenderer preview from cache/reports/.

@Composable
actual fun rememberPdfOut(): PdfOut {
    val context = LocalContext.current
    return remember(context) { AndroidPdfOut(context.applicationContext) }
}

class AndroidPdfOut(private val context: Context) : PdfOut {
    override val available: Boolean get() = true

    override fun write(doc: List<DocEl>, locale: ReportLocale, size: PageSize, generatedAtMs: Long): ByteArray {
        val out = ByteArrayOutputStream()
        PdfWriter(locale, size).write(doc, generatedAtMs, out)
        return out.toByteArray()
    }

    /** Like v0.4: the PDF is a file in cache/reports/ (deleted after an hour), rendered from there. */
    override fun preview(name: String, pdf: ByteArray, widthPx: Int): ImageBitmap? = runCatching {
        val f = ReportFiles.file(context, ReportFiles.safeName(name))
        f.writeBytes(pdf)
        ReportFiles.renderFirstPage(f, widthPx)?.asImageBitmap()
    }.getOrNull()
}
