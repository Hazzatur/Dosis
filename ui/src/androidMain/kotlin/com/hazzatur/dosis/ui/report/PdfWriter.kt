package com.hazzatur.dosis.ui.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.hazzatur.dosis.shared.report.PagePlan
import java.io.OutputStream
import java.util.Locale

/**
 * Draws a [DocEl] list into a PDF with [PdfDocument] + [StaticLayout]: measure every block, let the pure
 * [PagePlan] decide the page breaks (table headers repeated), then draw. The default typeface (Roboto) covers
 * Spanish accents; status words are always written out, never shown by colour alone (the page may be printed
 * in black and white).
 */
internal class PdfWriter(private val L: ReportLocale, private val size: PageSize) {
    private val locale: Locale = Locale.forLanguageTag(L.language.tag)
    private val margin = 42f
    private val footerHeight = 26f
    private val contentWidth = size.width - 2 * margin
    private val bodyHeight = size.height - 2 * margin - footerHeight
    private val cellPad = 3f

    private fun paint(sizePt: Float, bold: Boolean = false, gray: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePt
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        color = if (gray) Color.rgb(70, 70, 70) else Color.BLACK
        textLocale = locale
    }

    private val title = paint(16f, bold = true)
    private val heading = paint(13f, bold = true)
    private val body = paint(10f)
    private val bodyBold = paint(10f, bold = true)
    private val large = paint(12.5f)
    private val small = paint(8.5f, gray = true)
    private val cell = paint(9f)
    private val cellBold = paint(9f, bold = true)
    private val line = Paint().apply { color = Color.rgb(150, 150, 150); strokeWidth = 0.6f }
    private val headerFill = Paint().apply { color = Color.rgb(225, 225, 225) }
    private val zebraFill = Paint().apply { color = Color.rgb(244, 244, 244) }

    /** One measured block: [plan] for pagination, [draw] at a top-left position. */
    private class Measured(val plan: PagePlan.Block, val draw: (Canvas, Float, Float) -> Unit)

    private fun layout(text: String, p: TextPaint, width: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt().coerceAtLeast(1))
            .setAlignment(align).setLineSpacing(0f, 1.1f).setIncludePad(false).build()

    private fun textBlock(text: String, p: TextPaint, before: Float, after: Float, keepWithNext: Boolean = false): Measured {
        val l = layout(text, p, contentWidth)
        return Measured(PagePlan.Block(before + l.height + after, keepWithNext)) { c, x, y ->
            c.save(); c.translate(x, y + before); l.draw(c); c.restore()
        }
    }

    private fun measure(doc: List<DocEl>): List<Measured> {
        val out = mutableListOf<Measured>()
        var tableId = 0
        for (el in doc) when (el) {
            is DocEl.Title -> out += textBlock(el.text, title, 0f, 6f)
            is DocEl.Heading -> out += textBlock(el.text, heading, 12f, 4f, keepWithNext = true)
            is DocEl.Para -> out += textBlock(el.text, when { el.small -> small; el.bold -> bodyBold; el.large -> large; else -> body }, 1f, 3f)
            is DocEl.Gap -> out += Measured(PagePlan.Block(el.points)) { _, _, _ -> }
            is DocEl.Lines -> {
                val gap = 20f
                out += Measured(PagePlan.Block(gap * el.count + 4f)) { c, x, y ->
                    for (i in 1..el.count) c.drawLine(x + 12f, y + gap * i, x + contentWidth, y + gap * i, line)
                }
            }
            is DocEl.Table -> {
                tableId++
                val total = el.weights.sum()
                val widths = el.weights.map { it / total * contentWidth }
                fun row(cells: List<String>, isHeader: Boolean, zebra: Boolean): Measured {
                    val layouts = cells.mapIndexed { i, t ->
                        val align = if (i in el.numeric) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                        layout(t, if (isHeader) cellBold else cell, widths[i] - 2 * cellPad, align)
                    }
                    val h = (layouts.maxOfOrNull { it.height } ?: 0).toFloat() + 2 * cellPad
                    return Measured(PagePlan.Block(h, keepWithNext = isHeader, tableId = tableId, isTableHeader = isHeader)) { c, x, y ->
                        if (isHeader) c.drawRect(x, y, x + contentWidth, y + h, headerFill)
                        else if (zebra) c.drawRect(x, y, x + contentWidth, y + h, zebraFill)
                        var cx = x
                        layouts.forEachIndexed { i, l ->
                            c.save(); c.translate(cx + cellPad, y + cellPad); l.draw(c); c.restore()
                            cx += widths[i]
                        }
                        c.drawLine(x, y + h, x + contentWidth, y + h, line)
                    }
                }
                out += row(el.header, isHeader = true, zebra = false)
                el.rows.forEachIndexed { i, r -> out += row(r, isHeader = false, zebra = i % 2 == 1) }
                out += Measured(PagePlan.Block(4f)) { _, _, _ -> }
            }
        }
        return out
    }

    /** Writes the whole document to [out]; returns the number of pages. */
    fun write(doc: List<DocEl>, generatedAtMs: Long, out: OutputStream): Int {
        val blocks = measure(doc)
        val pages = PagePlan.plan(blocks.map { it.plan }, bodyHeight)
        val pdf = PdfDocument()
        try {
            val footer = L.s("report_footer", L.dateTime(generatedAtMs))
            pages.forEachIndexed { n, placed ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(size.width, size.height, n + 1).create())
                val c = page.canvas
                c.save()
                // Clip to the body so an oversized block never runs into the footer.
                c.clipRect(margin, margin, margin + contentWidth, margin + bodyHeight)
                placed.forEach { p -> blocks[p.index].draw(c, margin, margin + p.y) }
                c.restore()
                val fy = size.height - margin - footerHeight + 12f
                c.drawLine(margin, fy - 10f, margin + contentWidth, fy - 10f, line)
                val pageText = L.s("report_page", n + 1, pages.size)
                val left = layout(footer, small, contentWidth * 0.75f)
                c.save(); c.translate(margin, fy); left.draw(c); c.restore()
                val right = layout(pageText, small, contentWidth * 0.25f, Layout.Alignment.ALIGN_OPPOSITE)
                c.save(); c.translate(margin + contentWidth * 0.75f, fy); right.draw(c); c.restore()
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
        return pages.size
    }
}
