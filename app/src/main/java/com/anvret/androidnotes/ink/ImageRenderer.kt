package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageTheme
import kotlin.math.PI

private const val MISSING_FILL = 0xFFE0E0E0.toInt()
private const val MISSING_LINE = 0xFF9E9E9E.toInt()
private const val MISSING_LINE_MM = 0.5f

/**
 * Draws the images of a page on any canvas scaled to its units (mm): the screen, a thumbnail, a
 * PDF. They keep their real colors in every theme; only what stands for a missing one follows it.
 * Not thread-safe.
 */
class ImageRenderer(theme: PageTheme = PageTheme.LIGHT) {
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint().apply { color = theme.shown(MISSING_FILL) }
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.shown(MISSING_LINE)
            style = Paint.Style.STROKE
            strokeWidth = MISSING_LINE_MM
        }
    private val destination = RectF()

    /** Draws the [part] of the image that shows, or a gray frame with a cross if it is null. */
    fun draw(canvas: Canvas, image: PageImage, part: DecodedPart?) =
        inPlace(canvas, image) { width, height ->
            if (part == null) {
                drawMissing(canvas, width, height)
                return@inPlace
            }
            val scaleX = width / part.width
            val scaleY = height / part.height
            drawPart(
                canvas,
                part.bitmap,
                part.region.left * scaleX,
                part.region.top * scaleY,
                part.region.right * scaleX,
                part.region.bottom * scaleY,
            )
        }

    /**
     * Runs [draw] with the corner of the whole [image] at the origin of [canvas], turned like it,
     * and cut at its crop. It is given the size of the whole image, in millimeters.
     */
    inline fun inPlace(canvas: Canvas, image: PageImage, draw: (Float, Float) -> Unit) {
        val width = image.width / MICROMETERS_PER_MM
        val height = image.height / MICROMETERS_PER_MM
        val checkpoint = canvas.save()
        canvas.translate(image.centerX / MICROMETERS_PER_MM, image.centerY / MICROMETERS_PER_MM)
        canvas.rotate((image.rotation * 180 / PI).toFloat())
        canvas.translate(-width / 2, -height / 2)
        val crop = image.crop
        if (crop != ImageCrop.WHOLE) {
            canvas.clipRect(
                crop.left * width,
                crop.top * height,
                crop.right * width,
                crop.bottom * height,
            )
        }
        draw(width, height)
        canvas.restoreToCount(checkpoint)
    }

    /** For [inPlace]. Its edges are not smoothed, so that nothing shows between two tiles. */
    fun drawPart(
        canvas: Canvas,
        bitmap: Bitmap,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) {
        destination.set(left, top, right, bottom)
        canvas.drawBitmap(bitmap, null, destination, bitmapPaint)
    }

    /** For [inPlace]: the image is there, but its file is not. */
    fun drawMissing(canvas: Canvas, width: Float, height: Float) {
        canvas.drawRect(0f, 0f, width, height, fillPaint)
        canvas.drawRect(0f, 0f, width, height, linePaint)
        canvas.drawLine(0f, 0f, width, height, linePaint)
        canvas.drawLine(0f, height, width, 0f, linePaint)
    }
}
