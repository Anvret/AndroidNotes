package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground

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

    /** Draws the whole page with its top left corner at the origin of [canvas]. */
    fun draw(canvas: Canvas, page: Page, pixelsPerMm: Float) {
        val checkpoint = canvas.save()
        canvas.scale(pixelsPerMm, pixelsPerMm)
        for (layer in PageLayer.entries) drawLayer(canvas, page, layer)
        canvas.restoreToCount(checkpoint)
    }

    /** Draws one layer on a canvas already scaled to page units (mm). */
    fun drawLayer(canvas: Canvas, page: Page, layer: PageLayer) {
        when (layer) {
            PageLayer.BACKGROUND -> drawBackground(canvas, page)
            // No stroke is loaded yet.
            PageLayer.HIGHLIGHTER,
            PageLayer.PEN -> Unit
        }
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
