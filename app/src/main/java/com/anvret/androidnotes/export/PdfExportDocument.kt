package com.anvret.androidnotes.export

import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import com.anvret.androidnotes.ink.PageColors
import com.anvret.androidnotes.ink.PageRenderer
import com.anvret.androidnotes.ink.StrokePathRenderer
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.Stroke
import java.io.OutputStream

/** Draws a stroke as vectors, on a canvas scaled to page units (mm). */
fun interface PdfStrokeRenderer {
    fun draw(canvas: Canvas, stroke: Stroke)
}

/** A new renderer for one document: it is not thread-safe. */
fun pdfStrokeRenderer(style: PdfStrokeStyle): PdfStrokeRenderer =
    when (style) {
        PdfStrokeStyle.OUTLINE -> StrokeOutlineRenderer()
        PdfStrokeStyle.LINE -> {
            val line = StrokePathRenderer()
            PdfStrokeRenderer { canvas, stroke -> line.draw(canvas, stroke) }
        }
    }

/**
 * A PDF made with Android's [PdfDocument]. Android keeps the drawing of every page, in native
 * memory, until [close].
 *
 * @param colors the light ones: a PDF is never dark
 * @param strokeRenderer how a stroke becomes a path
 */
class PdfExportDocument(
    private val colors: PageColors,
    private val strokeRenderer: PdfStrokeRenderer,
) : ExportDocument {
    private val document = PdfDocument()
    private val pageRenderer = PageRenderer(colors)
    private var pageCount = 0

    override fun addPage(page: Page, strokes: List<Stroke>) {
        val size = page.size
        val info =
            PdfDocument.PageInfo.Builder(
                    wholePoints(size.widthMm),
                    wholePoints(size.heightMm),
                    ++pageCount,
                )
                .create()
        val pdfPage = document.startPage(info)
        try {
            val canvas = pdfPage.canvas
            // The size of a PDF page is in whole points: without this, a white line could show
            // where it is a bit larger than the paper.
            canvas.drawColor(colors.paper)
            canvas.scale(POINTS_PER_MM, POINTS_PER_MM)
            pageRenderer.drawBackground(canvas, page)
            canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
            for (stroke in strokes) {
                if (stroke.deletedAt == null) strokeRenderer.draw(canvas, stroke)
            }
        } finally {
            // Even after a failure: a document with an open page cannot be closed.
            document.finishPage(pdfPage)
        }
    }

    override fun writeTo(output: OutputStream) = document.writeTo(output)

    override fun close() = document.close()
}
