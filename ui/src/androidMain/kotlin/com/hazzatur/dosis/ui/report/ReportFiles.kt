package com.hazzatur.dosis.ui.report

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File

/**
 * Report files live only in cacheDir/reports (exposed by FileProvider, see res/xml/file_paths.xml) and are
 * deleted after [MAX_AGE_MS]. File names carry a date only, never a name or a medicine.
 */
internal object ReportFiles {
    const val MAX_AGE_MS = 60 * 60_000L

    fun dir(context: Context): File = File(context.cacheDir, "reports").apply { mkdirs() }

    /** Deletes report files older than [maxAgeMs] (all of them with 0). Never throws. */
    fun cleanup(context: Context, nowMs: Long = System.currentTimeMillis(), maxAgeMs: Long = MAX_AGE_MS) {
        runCatching {
            File(context.cacheDir, "reports").listFiles()?.forEach { f ->
                if (nowMs - f.lastModified() >= maxAgeMs) f.delete()
            }
        }
    }

    fun file(context: Context, name: String): File = File(dir(context), name)

    /** Only letters, digits, '.', '_' and '-' in a file name (the names are app-made: a date, never data). */
    fun safeName(name: String): String = name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun uriFor(context: Context, f: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".files", f)

    /** ACTION_SEND chooser for [f], with read permission granted to the receiving app only. */
    fun share(context: Context, f: File, mime: String, chooserTitle: String) {
        val uri = uriFor(context, f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(f.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun shareText(context: Context, text: String, chooserTitle: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle))
    }

    /** First page as a bitmap, [widthPx] wide (for the on-screen preview). Null if it can't be read. */
    fun renderFirstPage(f: File, widthPx: Int): Bitmap? = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) return@use null
                r.openPage(0).use { p ->
                    val h = (widthPx.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }.getOrNull()
}
