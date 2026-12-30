package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.Stroke

/** How far inside the page the middle of a stroke stays, in micrometers. */
private const val INSET = 2_000

/** The longest side of a selection cannot be made shorter than this, in millimeters. */
private const val MIN_SIDE_MM = 2f

/**
 * How far strokes can be moved, resized and turned together. A stroke can pass the edge of its
 * page, where it is cut, but a point near its middle stays on the page: no stroke can be hidden
 * entirely, so each of them can always be selected again and brought back. A stroke already closer
 * to the edge can stay there. Nothing allocates, except the creation.
 *
 * @param bounds around the ink of all the [strokes]
 */
class PageLimits(strokes: List<PageStroke>, page: PageSize, bounds: MmBox) {
    // By stroke, in micrometers: the point to keep on the page, and where it can go.
    private val x: IntArray
    private val y: IntArray
    private val left: IntArray
    private val top: IntArray
    private val right: IntArray
    private val bottom: IntArray

    // For a move, which is the most common change.
    private val moveX: IntRange
    private val moveY: IntRange

    /** The smallest size, when the widths of the strokes stay the same. At most 1. */
    private val minScale: Double

    /** The same when they follow the size. */
    private val minScaleOfWidths: Double

    /** The largest size: that of the page. At least 1. */
    private val maxScale: Double

    init {
        val width = (page.widthMm * MICROMETERS_PER_MM).toInt()
        val height = (page.heightMm * MICROMETERS_PER_MM).toInt()
        val withPoints = strokes.filter { it.stroke.points.size > 0 }
        val kept = IntArray(withPoints.size) { keptPoint(withPoints[it], width, height) }
        x = IntArray(kept.size) { withPoints[it].stroke.points.x(kept[it]) }
        y = IntArray(kept.size) { withPoints[it].stroke.points.y(kept[it]) }
        left = IntArray(kept.size) { minOf(INSET, x[it]) }
        top = IntArray(kept.size) { minOf(INSET, y[it]) }
        right = IntArray(kept.size) { maxOf(width - INSET, x[it]) }
        bottom = IntArray(kept.size) { maxOf(height - INSET, y[it]) }
        moveX = range(left, right, x)
        moveY = range(top, bottom, y)

        val boxWidth = bounds.right - bounds.left
        val boxHeight = bounds.bottom - bounds.top
        minScale = (MIN_SIDE_MM / maxOf(boxWidth, boxHeight)).toDouble().coerceIn(0.0, 1.0)
        val thinnest = strokes.minOf { it.stroke.width }.coerceAtLeast(1)
        minScaleOfWidths = maxOf(minScale, minOf(1.0, Stroke.MIN_WIDTH / thinnest.toDouble()))
        maxScale =
            minOf(page.widthMm / boxWidth, page.heightMm / boxHeight).toDouble().coerceAtLeast(1.0)
    }

    private fun range(low: IntArray, high: IntArray, kept: IntArray): IntRange {
        var first = Int.MIN_VALUE
        var last = Int.MAX_VALUE
        for (index in kept.indices) {
            first = maxOf(first, low[index] - kept[index])
            last = minOf(last, high[index] - kept[index])
        }
        return first..last
    }

    fun clampX(dx: Int): Int = dx.coerceIn(moveX)

    fun clampY(dy: Int): Int = dy.coerceIn(moveY)

    /**
     * The size nearest to [scale] that the strokes can take around a point that stays in place, in
     * micrometers. Never negative: they cannot be turned over.
     */
    fun clampScale(
        scale: Double,
        anchorX: Double,
        anchorY: Double,
        keepsWidths: Boolean,
    ): Double {
        var max = maxScale
        for (index in x.indices) {
            max = minOf(max, maxScale(x[index], left[index], right[index], anchorX))
            max = minOf(max, maxScale(y[index], top[index], bottom[index], anchorY))
        }
        // They get closer to a point of the page, so making them smaller hides none of them.
        val min = if (keepsWidths) minScale else minScaleOfWidths
        return scale.coerceIn(min, max.coerceAtLeast(1.0))
    }

    private fun maxScale(kept: Int, low: Int, high: Int, anchor: Double): Double {
        val distance = kept - anchor
        return when {
            distance > 0 -> (high - anchor) / distance
            distance < 0 -> (low - anchor) / distance
            else -> Double.POSITIVE_INFINITY
        }
    }

    /**
     * Moves the strokes as little as possible after a [turn], to keep them on the page. Returns
     * false if there is no place for all of them in this direction: they are too long.
     */
    fun bringBack(turn: Similarity): Boolean {
        var minX = Double.NEGATIVE_INFINITY
        var maxX = Double.POSITIVE_INFINITY
        var minY = Double.NEGATIVE_INFINITY
        var maxY = Double.POSITIVE_INFINITY
        for (index in x.indices) {
            val turnedX = turn.mapX(x[index].toDouble(), y[index].toDouble())
            val turnedY = turn.mapY(x[index].toDouble(), y[index].toDouble())
            minX = maxOf(minX, left[index] - turnedX)
            maxX = minOf(maxX, right[index] - turnedX)
            minY = maxOf(minY, top[index] - turnedY)
            maxY = minOf(maxY, bottom[index] - turnedY)
        }
        if (minX > maxX || minY > maxY) return false
        turn.moveBy(0.0.coerceIn(minX, maxX), 0.0.coerceIn(minY, maxY))
        return true
    }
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
