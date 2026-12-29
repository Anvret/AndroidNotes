package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool

/** The layers of a page, from the bottom to the top. */
enum class PageLayer {
    BACKGROUND,
    HIGHLIGHTER,
    PEN,
}

/** ARGB colors of the paper and of the lines or dots printed on it. */
data class PageColors(val paper: Int, val pattern: Int)

private const val LINE_WIDTH_MM = 0.2f
private const val DOT_DIAMETER_MM = 0.5f
private const val MICROMETERS_PER_MM = 1000f

/**
 * Draws pages on any canvas: the screen, a bitmap. It knows nothing about the view, but it reuses
 * its paints: each thread needs its own instance.
 */
class PageRenderer(private val colors: PageColors) {
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.pattern
            strokeWidth = LINE_WIDTH_MM
        }

    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.pattern
            style = Paint.Style.STROKE
            strokeWidth = DOT_DIAMETER_MM
            strokeCap = Paint.Cap.ROUND
        }

    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

    private val strokePath = Path()

    /**
     * Draws the whole page with its top left corner at the origin of [canvas].
     *
     * @param strokes in drawing order; the deleted ones are not drawn
     */
    fun draw(canvas: Canvas, page: Page, strokes: List<Stroke>, pixelsPerMm: Float) {
        val checkpoint = canvas.save()
        canvas.scale(pixelsPerMm, pixelsPerMm)
        for (layer in PageLayer.entries) drawLayer(canvas, page, layer, strokes)
        canvas.restoreToCount(checkpoint)
    }

    /** Draws one layer on a canvas already scaled to page units (mm). */
    fun drawLayer(
        canvas: Canvas,
        page: Page,
        layer: PageLayer,
        strokes: List<Stroke> = emptyList(),
    ) {
        when (layer) {
            PageLayer.BACKGROUND -> drawBackground(canvas, page)
            PageLayer.HIGHLIGHTER -> drawStrokes(canvas, page, strokes, StrokeTool.HIGHLIGHTER)
            PageLayer.PEN -> drawStrokes(canvas, page, strokes, StrokeTool.PEN)
        }
    }

    private fun drawStrokes(canvas: Canvas, page: Page, strokes: List<Stroke>, tool: StrokeTool) {
        val size = page.size
        val checkpoint = canvas.save()
        canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
        for (stroke in strokes) {
            if (stroke.tool == tool && stroke.deletedAt == null) drawStroke(canvas, stroke)
        }
        canvas.restoreToCount(checkpoint)
    }

    /** One path per stroke, so that a transparent stroke crossing itself does not get darker. */
    private fun drawStroke(canvas: Canvas, stroke: Stroke) {
        val points = stroke.points
        if (points.size == 0) return
        strokePaint.color = stroke.color
        strokePaint.strokeWidth = stroke.width / MICROMETERS_PER_MM
        val startX = points.x(0) / MICROMETERS_PER_MM
        val startY = points.y(0) / MICROMETERS_PER_MM
        if (points.size == 1) {
            canvas.drawPoint(startX, startY, strokePaint)
            return
        }
        strokePath.rewind()
        strokePath.moveTo(startX, startY)
        for (index in 1 until points.size) {
            strokePath.lineTo(
                points.x(index) / MICROMETERS_PER_MM,
                points.y(index) / MICROMETERS_PER_MM,
            )
        }
        canvas.drawPath(strokePath, strokePaint)
    }

    private fun drawBackground(canvas: Canvas, page: Page) {
        val size = page.size
        val checkpoint = canvas.save()
        canvas.clipRect(0f, 0f, size.widthMm, size.heightMm)
        canvas.drawColor(colors.paper)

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
