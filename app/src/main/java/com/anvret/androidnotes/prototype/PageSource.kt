package com.anvret.androidnotes.prototype

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.anvret.androidnotes.model.PageSize
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import kotlin.math.roundToInt

/** What the tiles are drawn from. Only used by the thread of [TileWorker]. */
interface PageSource : Closeable {
    val sizes: List<PageSize>

    /** Draws the part of a page that starts at ([leftPx], [topPx]) at this scale. */
    fun draw(bitmap: Bitmap, page: Int, pxPerMm: Float, leftPx: Float, topPx: Float)
}

/**
 * The real PDF, by Android's PdfRenderer. Its calls share one lock for the whole app, whatever the
 * document (read in the sources of Android 37, `PdfProcessor.sPdfiumLock`): more than one thread
 * would gain nothing.
 */
class RendererSource(file: File) : PageSource {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer =
        try {
            PdfRenderer(descriptor)
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }

    /** Opening a page reads it: the last one stays open, the tiles come page by page. */
    private var page: PdfRenderer.Page? = null
    private val matrix = Matrix()

    override val sizes: List<PageSize> =
        List(renderer.pageCount) { index ->
            // In whole points: this is all PdfRenderer says.
            open(index).let { PageSize(it.width * MM_PER_POINT, it.height * MM_PER_POINT) }
        }

    private fun open(index: Int): PdfRenderer.Page {
        page?.let {
            if (it.index == index) return it
            // Forgotten first: a page is closed only once, even if opening the next one fails.
            page = null
            it.close()
        }
        return renderer.openPage(index).also { page = it }
    }

    override fun draw(bitmap: Bitmap, page: Int, pxPerMm: Float, leftPx: Float, topPx: Float) {
        // PdfRenderer draws over what is there, and a PDF page has no paper.
        bitmap.eraseColor(Color.WHITE)
        val scale = pxPerMm * MM_PER_POINT
        matrix.setScale(scale, scale)
        matrix.postTranslate(-leftPx, -topPx)
        open(page).render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    }

    override fun close() {
        page?.close()
        page = null
        renderer.close()
    }
}

/** The images mode: every page is a WebP made once from the PDF, at a fixed resolution. */
class ImageSource(file: File, private val dpi: Int) : PageSource {
    private val pdf = RendererSource(file)
    override val sizes: List<PageSize> = pdf.sizes
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var shownPage = -1
    private var image: Bitmap? = null

    /** The size of the image file of the last page made, and how long it took to make. */
    @Volatile
    var fileBytes = 0
        private set

    @Volatile
    var importMs = 0.0
        private set

    override fun draw(bitmap: Bitmap, page: Int, pxPerMm: Float, leftPx: Float, topPx: Float) {
        if (page != shownPage) {
            image = import(page)
            shownPage = page
        }
        val scale = pxPerMm * 25.4f / dpi
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            translate(-leftPx, -topPx)
            scale(scale, scale)
            drawBitmap(checkNotNull(image), 0f, 0f, paint)
        }
    }

    private fun import(page: Int): Bitmap {
        val start = System.nanoTime()
        val pxPerMm = dpi / 25.4f
        val size = sizes[page]
        val drawn =
            Bitmap.createBitmap(
                (size.widthMm * pxPerMm).roundToInt(),
                (size.heightMm * pxPerMm).roundToInt(),
                Bitmap.Config.ARGB_8888,
            )
        pdf.draw(drawn, page, pxPerMm, 0f, 0f)
        val bytes = ByteArrayOutputStream()
        drawn.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, bytes)
        drawn.recycle()
        fileBytes = bytes.size()
        importMs = (System.nanoTime() - start) / 1e6
        return BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size())
    }

    override fun close() = pdf.close()

    private companion object {
        const val QUALITY = 90
    }
}
