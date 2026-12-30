package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.ceil

/** The preview of a page is only seen for an instant, enlarged: it must above all be quick. */
private const val PREVIEW_PIXELS_PER_MM = 1.5f

/** The same change for a canvas. */
fun Similarity.toMatrix() =
    Matrix().also {
        val (a, b) = a.toFloat() to b.toFloat()
        it.setValues(floatArrayOf(a, -b, x.toFloat(), b, a, y.toFloat(), 0f, 0f, 1f))
    }

/**
 * Draws the pictures of the dry layer on worker threads, with a software canvas: the meshes of ink
 * never reach the GPU. The pictures are transparent, the background of the page is under them.
 */
class InkPainter {
    /** They cannot be shared between threads. */
    private val strokeRenderers = ThreadLocal.withInitial { CanvasStrokeRenderer.create() }
    private val pageRenderers = ThreadLocal.withInitial { StrokePathRenderer() }

    /**
     * Returns null if there is no ink in the tile, or if it is not needed any more. Its corner is
     * at [leftPx], [topPx] from the one of the page.
     */
    fun paintTile(
        request: PictureRequest<Bitmap>,
        leftPx: Float,
        topPx: Float,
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
                canvas.translate(-leftPx, -topPx)
                canvas.scale(pixelsPerMm, pixelsPerMm)
            }
            renderer.draw(canvas, stroke.shape.ink(theme), toPixels)
        }
        // Sent to the GPU now, rather than in the frame that shows it.
        bitmap?.prepareToDraw()
        return bitmap
    }

    /**
     * Draws selected strokes as they will be after a change. Those whose outline only turns are
     * drawn as in the tiles. The other pen strokes are plain lines, much quicker than computing
     * their outline at each step.
     */
    fun paintLive(request: LiveRequest, pixelsPerMm: Float, theme: PageTheme): Bitmap? {
        val area = request.area
        val bitmap =
            Bitmap.createBitmap(
                ceil((area.right - area.left) * pixelsPerMm).toInt().coerceAtLeast(1),
                ceil((area.bottom - area.top) * pixelsPerMm).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        // Filled exactly, because it is drawn on the exact size of the area.
        val scaleX = bitmap.width / (area.right - area.left)
        val scaleY = bitmap.height / (area.bottom - area.top)
        canvas.scale(scaleX, scaleY)
        canvas.translate(-area.left, -area.top)
        val toPixels = Matrix().apply { setScale(scaleX, scaleY) }
        val change = request.change.toMatrix()
        val changeToPixels = Matrix(toPixels).apply { preConcat(change) }
        val changeInMicrometers = request.change.inUnits(MICROMETERS_PER_MM.toDouble(), 0.0, 0.0)
        val inkRenderer = strokeRenderers.get()!!
        val pathRenderer = pageRenderers.get()!!
        for (stroke in request.strokes.strokes) {
            if (request.isCanceled) return null
            // Smaller strokes, but not thinner.
            val margin = if (request.keepsWidths) stroke.stroke.width / MICROMETERS_PER_MM else 0f
            val bounds = stroke.shape.bounds.changedBy(request.change).grownBy(margin)
            if (!stroke.isShown || !bounds.intersects(area)) continue
            val isPen = stroke.stroke.tool == StrokeTool.PEN
            if (isPen && !request.keepsWidths) {
                canvas.save()
                canvas.concat(change)
                inkRenderer.draw(canvas, stroke.shape.ink(theme), changeToPixels)
                canvas.restore()
                continue
            }
            // The same as what will be saved.
            val changed = stroke.stroke.changedBy(changeInMicrometers, request.keepsWidths)
            if (isPen) pathRenderer.draw(canvas, changed, theme)
            else inkRenderer.draw(canvas, changed.toInkStroke(theme), toPixels)
        }
        bitmap.prepareToDraw()
        return bitmap
    }

    /**
     * Draws the whole page, or the whole area of the picture. The pen strokes are plain lines: ink
     * would first have to compute the outline of all of them, and at this size they look the same.
     */
    fun paintPreview(request: PictureRequest<Bitmap>, theme: PageTheme): Bitmap? {
        if (request.ink.strokes.none { it.isShown }) return null
        val area = request.picture.area
        val widthMm = area.right - area.left
        val heightMm = area.bottom - area.top
        val bitmap =
            Bitmap.createBitmap(
                ceil(widthMm * PREVIEW_PIXELS_PER_MM).toInt(),
                ceil(heightMm * PREVIEW_PIXELS_PER_MM).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        // Filled exactly, because it is drawn on the exact size of the page.
        val scaleX = bitmap.width / widthMm
        val scaleY = bitmap.height / heightMm
        canvas.scale(scaleX, scaleY)
        canvas.translate(-area.left, -area.top)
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
