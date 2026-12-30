package com.anvret.androidnotes.export

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.ink.geometry.outlinesToPath
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.ink.toInkStroke
import com.anvret.androidnotes.model.Stroke

/**
 * Fills the exact outline of a stroke, as ink shapes it on screen. Slow: ink computes the outline.
 */
class StrokeOutlineRenderer : PdfStrokeRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun draw(canvas: Canvas, stroke: Stroke) {
        if (stroke.points.size == 0) return
        paint.color = drawnColor(stroke.tool, stroke.color)
        canvas.drawPath(outlineOf(stroke), paint)
    }

    /**
     * One path for the whole stroke, so that a transparent stroke crossing itself does not get
     * darker. Ink fills its outlines with the same rule: where a stroke crosses itself its outline
     * turns twice in the same direction, which "even-odd" would leave empty.
     */
    private fun outlineOf(stroke: Stroke): Path {
        val shape = stroke.toInkStroke().shape
        val path = Path()
        for (group in 0 until shape.getRenderGroupCount()) {
            path.addPath(shape.outlinesToPath(group))
        }
        path.fillType = Path.FillType.WINDING
        return path
    }
}
