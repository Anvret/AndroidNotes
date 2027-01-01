package com.anvret.androidnotes.export

import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.ink.ImageRenderer
import com.anvret.androidnotes.ink.MICROMETERS_PER_MM
import com.anvret.androidnotes.ink.PageColors
import com.anvret.androidnotes.ink.PageRenderer
import com.anvret.androidnotes.ink.StrokePathRenderer
import com.anvret.androidnotes.ink.decodeAtMost
import com.anvret.androidnotes.ink.imageSize
import com.anvret.androidnotes.ink.partIn
import com.anvret.androidnotes.ink.toBox
import com.anvret.androidnotes.model.ImageCrop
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
 * memory, until [close]. That includes the pixels of the images, which an [ImageBudget] limits.
 *
 * @param colors the light ones: a PDF is never dark
 * @param strokeRenderer how a stroke becomes a path
 * @param expectedPages how many pages will be added
 */
class PdfExportDocument(
    private val colors: PageColors,
    private val strokeRenderer: PdfStrokeRenderer,
    expectedPages: Int,
) : ExportDocument {
    private val document = PdfDocument()
    private val pageRenderer = PageRenderer(colors)
    private val imageRenderer = ImageRenderer()
    private val imageBudget = ImageBudget(expectedPages)
    private var pageCount = 0

    override fun addPage(page: Page, images: List<ImageFile>, strokes: List<Stroke>): Int {
        val size = page.size
        val info =
            PdfDocument.PageInfo.Builder(
                    wholePoints(size.widthMm),
                    wholePoints(size.heightMm),
                    ++pageCount,
                )
                .create()
        val pdfPage = document.startPage(info)
        val missingImages: Int
        try {
            val canvas = pdfPage.canvas
            // The size of a PDF page is in whole points: without this, a white line could show
            // where it is a bit larger than the paper.
            canvas.drawColor(colors.paper)
            canvas.scale(POINTS_PER_MM, POINTS_PER_MM)
            pageRenderer.drawBackground(canvas, page)
            canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
            missingImages = drawImages(canvas, page, images)
            for (stroke in strokes) {
                if (stroke.deletedAt == null) strokeRenderer.draw(canvas, stroke)
            }
        } finally {
            // Even after a failure: a document with an open page cannot be closed.
            document.finishPage(pdfPage)
        }
        return missingImages
    }

    /**
     * With their real colors, like the rest. Only what shows of them goes in the file: whoever gets
     * it must not find what was cut off. Returns how many could not be drawn.
     */
    private fun drawImages(canvas: Canvas, page: Page, images: List<ImageFile>): Int {
        var missing = 0
        val shown = images.mapNotNull { placed ->
            placed.image.partIn(page.size.toBox())?.let { part -> placed to part }
        }
        val wanted = shown.sumOf { (placed, part) -> bytes(placed, part) }
        val scale = imageBudget.scaleOfPage(wanted) * IMAGE_PIXELS_PER_MM
        for ((placed, part) in shown) {
            val width = placed.image.width / MICROMETERS_PER_MM * scale
            val height = placed.image.height / MICROMETERS_PER_MM * scale
            // Not recycled: the document still needs the pixels.
            val picture = placed.file?.let { decodeAtMost(it, part, width, height) }
            if (picture == null) missing++
            imageRenderer.draw(canvas, placed.image, picture)
        }
        return missing
    }

    private fun bytes(placed: ImageFile, part: ImageCrop): Long {
        val (width, height) = placed.file?.let(::imageSize) ?: return 0
        return exportedBytes(placed.image, part, width, height)
    }

    override fun writeTo(output: OutputStream) = document.writeTo(output)

    override fun close() = document.close()
}
