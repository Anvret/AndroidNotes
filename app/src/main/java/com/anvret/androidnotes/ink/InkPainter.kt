package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.ceil

/** The preview of a page is only seen for an instant, enlarged: it must above all be quick. */
private const val PREVIEW_PIXELS_PER_MM = 1.5f

/**
 * Draws the pictures of the dry layer on worker threads, with a software canvas: the meshes of ink
 * never reach the GPU. The pictures are transparent, the background of the page is under them.
 */
class InkPainter {
    /** They cannot be shared between threads. */
    private val strokeRenderers = ThreadLocal.withInitial { CanvasStrokeRenderer.create() }
    private val pageRenderers = ThreadLocal.withInitial { StrokePathRenderer() }

    /** Returns null if there is no ink in the tile, or if it is not needed any more. */
    fun paintTile(
        request: PictureRequest<Bitmap>,
        leftPx: Int,
        topPx: Int,
        widthPx: Int,
        heightPx: Int,
        pixelsPerMm: Float,
        theme: PageTheme,
    ): Bitmap? {
        val renderer = strokeRenderers.get()!!
        val toPixels = Matrix().apply { setScale(pixelsPerMm, pixelsPerMm) }
        var bitmap: Bitmap? = null
        var canvas: Canvas? = null
        for (stroke in request.ink.strokes) {
            if (request.isCanceled) return null
            if (!stroke.isShown || !stroke.shape.bounds.intersects(request.picture.area)) continue
            if (canvas == null) {
                bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                canvas = Canvas(bitmap)
                canvas.translate(-leftPx.toFloat(), -topPx.toFloat())
                canvas.scale(pixelsPerMm, pixelsPerMm)
            }
            renderer.draw(canvas, stroke.shape.ink(theme), toPixels)
        }
        // Sent to the GPU now, rather than in the frame that shows it.
        bitmap?.prepareToDraw()
        return bitmap
    }

    /**
     * Draws the whole page. The pen strokes are plain lines: ink would first have to compute the
     * outline of all of them, and at this size they look the same.
     */
    fun paintPreview(
        request: PictureRequest<Bitmap>,
        size: PageSize,
        theme: PageTheme,
    ): Bitmap? {
        if (request.ink.strokes.none { it.isShown }) return null
        val bitmap =
            Bitmap.createBitmap(
                ceil(size.widthMm * PREVIEW_PIXELS_PER_MM).toInt(),
                ceil(size.heightMm * PREVIEW_PIXELS_PER_MM).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        // Filled exactly, because it is drawn on the exact size of the page.
        val scaleX = bitmap.width / size.widthMm
        val scaleY = bitmap.height / size.heightMm
        canvas.scale(scaleX, scaleY)
        val toPixels = Matrix().apply { setScale(scaleX, scaleY) }
        val inkRenderer = strokeRenderers.get()!!
        val pathRenderer = pageRenderers.get()!!
        for (stroke in request.ink.strokes) {
            if (request.isCanceled) return null
            if (!stroke.isShown) continue
            when (stroke.stroke.tool) {
                // Its tip is not round, which shows even at this size.
                StrokeTool.HIGHLIGHTER ->
                    inkRenderer.draw(canvas, stroke.shape.ink(theme), toPixels)
                StrokeTool.PEN -> pathRenderer.draw(canvas, stroke.stroke, theme)
            }
        }
        bitmap.prepareToDraw()
        return bitmap
    }
}
