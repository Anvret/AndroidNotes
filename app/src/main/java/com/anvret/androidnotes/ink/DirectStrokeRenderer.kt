package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.Paint
import com.anvret.androidnotes.model.PageTheme

/**
 * Draws a dry stroke on the canvas of the screen until its tile is ready. It fills the outline of
 * ink, so that nothing moves when the tile comes, but as a path: some GPUs deform the meshes of ink
 * 1.0.0 (issue #66). For one thread.
 */
class DirectStrokeRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** Draws on a canvas already scaled to page units (mm). */
    fun draw(canvas: Canvas, shape: StrokeShape, theme: PageTheme) {
        paint.color = drawnColor(shape.stroke.tool, shape.stroke.color, theme)
        canvas.drawPath(shape.outline, paint)
    }
}
