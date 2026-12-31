package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize

/** How far inside the page the middle of a moved stroke stays, in micrometers. */
private const val INSET = 2_000

/**
 * How far strokes can be moved together, in micrometers. A stroke can pass the edge of its page,
 * where it is cut, but a point near its middle stays on the page: no stroke can be hidden entirely,
 * so each of them can always be selected again and brought back.
 */
class MoveLimits private constructor(private val x: IntRange, private val y: IntRange) {
    fun clampX(dx: Int): Int = dx.coerceIn(x)

    fun clampY(dy: Int): Int = dy.coerceIn(y)

    companion object {
        fun of(strokes: List<PageStroke>, page: PageSize): MoveLimits {
            val width = (page.widthMm * MICROMETERS_PER_MM).toInt()
            val height = (page.heightMm * MICROMETERS_PER_MM).toInt()
            var left = Int.MIN_VALUE
            var top = Int.MIN_VALUE
            var right = Int.MAX_VALUE
            var bottom = Int.MAX_VALUE
            for (stroke in strokes) {
                val points = stroke.stroke.points
                if (points.size == 0) continue
                val kept = keptPoint(stroke, width, height)
                // Already closer to the edge: it can stay there. 0 is always allowed.
                left = maxOf(left, minOf(0, INSET - points.x(kept)))
                top = maxOf(top, minOf(0, INSET - points.y(kept)))
                right = minOf(right, maxOf(0, width - INSET - points.x(kept)))
                bottom = minOf(bottom, maxOf(0, height - INSET - points.y(kept)))
            }
            return MoveLimits(left..right, top..bottom)
        }

        /** The point nearest to the middle of the stroke, among those that show if there are. */
        private fun keptPoint(stroke: PageStroke, width: Int, height: Int): Int {
            val points = stroke.stroke.points
            val bounds = stroke.shape.bounds
            val middleX = (bounds.left + bounds.right) / 2 * MICROMETERS_PER_MM
            val middleY = (bounds.top + bounds.bottom) / 2 * MICROMETERS_PER_MM
            var best = 0
            var bestDistance = Float.POSITIVE_INFINITY
            var isBestVisible = false
            for (index in 0 until points.size) {
                val isVisible = points.x(index) in 0..width && points.y(index) in 0..height
                if (isBestVisible && !isVisible) continue
                val dx = points.x(index) - middleX
                val dy = points.y(index) - middleY
                val distance = dx * dx + dy * dy
                if (distance < bestDistance || (isVisible && !isBestVisible)) {
                    best = index
                    bestDistance = distance
                    isBestVisible = isVisible
                }
            }
            return best
        }
    }
}
