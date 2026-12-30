package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints

/**
 * Draws strokes as plain lines through their points, with a constant width. Much quicker than ink,
 * and close enough where they are small. Each thread needs its own instance.
 */
class StrokePathRenderer {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

    private val path = Path()

    /**
     * Draws on a canvas already scaled to page units (mm). One path per stroke, so that a
     * transparent stroke crossing itself does not get darker.
     */
    fun draw(canvas: Canvas, stroke: Stroke, theme: PageTheme = PageTheme.LIGHT) {
        val points = stroke.points
        if (points.size == 0) return
        paint.color = drawnColor(stroke.tool, stroke.color, theme)
        val width = stroke.width / MICROMETERS_PER_MM
        val startX = points.x(0) / MICROMETERS_PER_MM
        val startY = points.y(0) / MICROMETERS_PER_MM
        if (points.stayInPlace()) {
            // A disc does not depend on how PDF code and viewers treat a line without length.
            paint.style = Paint.Style.FILL
            canvas.drawCircle(startX, startY, width / 2, paint)
            return
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        path.rewind()
        path.moveTo(startX, startY)
        for (index in 1 until points.size) {
            path.lineTo(points.x(index) / MICROMETERS_PER_MM, points.y(index) / MICROMETERS_PER_MM)
        }
        canvas.drawPath(path, paint)
    }
}

/** True for a dot: a single point, or a stylus held still. */
internal fun StrokePoints.stayInPlace(): Boolean {
    for (index in 1 until size) {
        if (x(index) != x(0) || y(index) != y(0)) return false
    }
    return true
}
