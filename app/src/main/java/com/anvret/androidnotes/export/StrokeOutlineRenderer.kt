package com.anvret.androidnotes.export

import android.graphics.Canvas
import android.graphics.Paint
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.ink.toInkStroke
import com.anvret.androidnotes.ink.toPath
import com.anvret.androidnotes.model.Stroke

/**
 * Fills the exact outline of a stroke, as ink shapes it on screen. Slow: ink computes the outline.
 */
class StrokeOutlineRenderer : PdfStrokeRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun draw(canvas: Canvas, stroke: Stroke) {
        if (stroke.points.size == 0) return
        paint.color = drawnColor(stroke.tool, stroke.color)
        canvas.drawPath(stroke.toInkStroke().shape.toPath(), paint)
    }
}
