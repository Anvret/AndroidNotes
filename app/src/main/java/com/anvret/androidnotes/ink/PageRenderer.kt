package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke

/** The real ARGB colors of the paper and of the lines or dots printed on it. */
data class PageColors(val paper: Int, val pattern: Int)

private const val LINE_WIDTH_MM = 0.2f
private const val DOT_DIAMETER_MM = 0.5f

/**
 * Draws pages on any canvas: the screen, a bitmap. It knows nothing about the view, but it reuses
 * its paints: each thread needs its own instance.
 *
 * @param theme [PageTheme.LIGHT] draws the real colors, on a screen or in a document
 */
class PageRenderer(colors: PageColors, private val theme: PageTheme = PageTheme.LIGHT) {
    private val paperColor = theme.shown(colors.paper)
    private val patternColor = theme.shown(colors.pattern)

    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = patternColor
            strokeWidth = LINE_WIDTH_MM
        }

    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = patternColor
            style = Paint.Style.STROKE
            strokeWidth = DOT_DIAMETER_MM
            strokeCap = Paint.Cap.ROUND
        }

    private val strokeRenderer = StrokePathRenderer()

    /**
     * Draws the whole page with its top left corner at the origin of [canvas].
     *
     * @param strokes in drawing order; the deleted ones are not drawn
     * @param drawImages draws what is between the paper and the strokes, in page units (mm)
     */
    fun draw(
        canvas: Canvas,
        page: Page,
        strokes: List<Stroke>,
        pixelsPerMm: Float,
        drawImages: (Canvas) -> Unit = {},
    ) {
        val checkpoint = canvas.save()
        canvas.scale(pixelsPerMm, pixelsPerMm)
        drawBackground(canvas, page)
        val size = page.size
        canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
        drawImages(canvas)
        for (stroke in strokes) if (stroke.deletedAt == null)
            strokeRenderer.draw(canvas, stroke, theme)
        canvas.restoreToCount(checkpoint)
    }

    /** Draws the paper on a canvas already scaled to page units (mm). */
    fun drawBackground(canvas: Canvas, page: Page) {
        val size = page.size
        val checkpoint = canvas.save()
        canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
        canvas.drawColor(paperColor)

        val pattern = BackgroundPattern(page.background, size)
        val spacing = pattern.spacingMm
        if (page.background == PageBackground.DOTTED) {
            // One dashed line per row, its dashes being round caps: far cheaper on the GPU than
            // thousands of circles.
            dotPaint.pathEffect = DashPathEffect(floatArrayOf(0f, spacing), 0f)
            val end = (pattern.columns + 0.5f) * spacing
            for (row in 1..pattern.rows) {
                canvas.drawLine(spacing, row * spacing, end, row * spacing, dotPaint)
            }
        } else {
            for (row in 1..pattern.rows) {
                canvas.drawLine(0f, row * spacing, size.widthMm, row * spacing, linePaint)
            }
            for (column in 1..pattern.columns) {
                canvas.drawLine(column * spacing, 0f, column * spacing, size.heightMm, linePaint)
            }
        }
        canvas.restoreToCount(checkpoint)
    }
}
