package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.Stroke
import kotlin.math.roundToInt

/** How far inside the page the middle of a stroke stays, in micrometers. */
private const val INSET = 2_000

/** The longest side of a selection cannot be made shorter than this, in millimeters. */
private const val MIN_SIDE_MM = 2f

/**
 * How far strokes can be moved, resized and turned together. A stroke can pass the edge of its
 * page, where it is cut, but a point near its middle stays on the page: no stroke can be hidden
 * entirely, so each of them can always be selected again and brought back. A stroke already closer
 * to the edge can stay there. The same goes for the middle of what shows of an image, which keeps
 * the sizes it can have alone. Nothing allocates, except the creation.
 *
 * @param bounds around the ink of all the [strokes], and the [images]
 */
class PageLimits(
    strokes: List<PageStroke>,
    page: PageSize,
    bounds: MmBox,
    images: List<PageImage> = emptyList(),
) {
    // By stroke, then by image, in micrometers: the point to keep on the page, and where it can go.
    private val x: IntArray
    private val y: IntArray
    private val left: IntArray
    private val top: IntArray
    private val right: IntArray
    private val bottom: IntArray

    private val width = (page.widthMm * MICROMETERS_PER_MM).toInt()
    private val height = (page.heightMm * MICROMETERS_PER_MM).toInt()

    // For a move, which is the most common change.
    private val moveX: IntRange
    private val moveY: IntRange

    /** The smallest size that every image can take, and the largest one. Around 1. */
    val minImageScale: Double = images.maxOfOrNull { it.smallestScale } ?: 0.0
    val maxImageScale: Double =
        images.minOfOrNull { it.largestScale(page) } ?: Double.POSITIVE_INFINITY

    /** The smallest size. At most 1. */
    private val minScale: Double

    /** The largest size: that of the page. At least 1. */
    private val maxScale: Double

    init {
        val withPoints = strokes.filter { it.stroke.points.size > 0 }
        val kept = IntArray(withPoints.size) { keptPoint(withPoints[it], width, height) }
        val strokesX = IntArray(kept.size) { withPoints[it].stroke.points.x(kept[it]) }
        val strokesY = IntArray(kept.size) { withPoints[it].stroke.points.y(kept[it]) }
        x = strokesX + IntArray(images.size) { images[it].visibleCenterX.roundToInt() }
        y = strokesY + IntArray(images.size) { images[it].visibleCenterY.roundToInt() }
        left = IntArray(x.size) { minOf(INSET, x[it]) }
        top = IntArray(x.size) { minOf(INSET, y[it]) }
        right = IntArray(x.size) { maxOf(width - INSET, x[it]) }
        bottom = IntArray(x.size) { maxOf(height - INSET, y[it]) }
        moveX = range(left, right, x)
        moveY = range(top, bottom, y)

        val boxWidth = bounds.right - bounds.left
        val boxHeight = bounds.bottom - bounds.top
        val minOfBox = (MIN_SIDE_MM / maxOf(boxWidth, boxHeight)).toDouble().coerceIn(0.0, 1.0)
        val thinnest = strokes.minOfOrNull { it.stroke.width.coerceAtLeast(1) }
        val minOfWidths = if (thinnest == null) 0.0 else Stroke.MIN_WIDTH / thinnest.toDouble()
        minScale = maxOf(minOfBox, minOf(1.0, minOfWidths), minImageScale)
        val maxOfBox = minOf(page.widthMm / boxWidth, page.heightMm / boxHeight).toDouble()
        maxScale = minOf(maxOfBox, maxImageScale).coerceAtLeast(1.0)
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
     * The size nearest to [scale] that the strokes can take, widths included, around a point that
     * stays in place, in micrometers. Never negative: they cannot be turned over.
     */
    fun clampScale(scale: Double, anchorX: Double, anchorY: Double): Double {
        var max = maxScale
        for (index in x.indices) {
            max = minOf(max, maxScale(x[index], left[index], right[index], anchorX))
            max = minOf(max, maxScale(y[index], top[index], bottom[index], anchorY))
        }
        // They get closer to a point of the page, so making them smaller hides none of them.
        return scale.coerceIn(minScale, max.coerceAtLeast(1.0))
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
     * Whether no stroke is hidden after a [change] made by pulling this [corner], see
     * [FixedWidths].
     */
    internal fun allow(change: Similarity, corner: SelectionHandle): Boolean {
        for (i in x.indices) {
            val newX = change.mapX(x[i].toDouble(), y[i].toDouble())
            val newY = change.mapY(x[i].toDouble(), y[i].toDouble())
            // On the other side, a stroke can touch the edge: the ink stays on the page there.
            val minX = if (corner.isRight) minOf(left[i], 0) else left[i]
            val maxX = if (corner.isRight) right[i] else maxOf(right[i], width)
            val minY = if (corner.isBottom) minOf(top[i], 0) else top[i]
            val maxY = if (corner.isBottom) bottom[i] else maxOf(bottom[i], height)
            if (newX < minX || newX > maxX || newY < minY || newY > maxY) return false
        }
        return true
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
