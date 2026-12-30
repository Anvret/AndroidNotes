package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity

/** The longest side of the points cannot be made shorter than this, in micrometers. */
private const val MIN_SIDE = 2_000.0

/** Enough to find a size to less than a micrometer. */
private const val SEARCH_STEPS = 20

/**
 * A resize that leaves the widths of the strokes as they are: only their points are scaled, so the
 * ink is not. The opposite corner of the ink stays in place all the same. All is in micrometers.
 * Nothing allocates, except the creation. Main thread only.
 */
internal class FixedWidths(
    strokes: List<PageStroke>,
    page: PageSize,
    private val limits: PageLimits,
) {
    private val pageWidth = (page.widthMm * MICROMETERS_PER_MM).toDouble()
    private val pageHeight = (page.heightMm * MICROMETERS_PER_MM).toDouble()

    // By stroke: around its points, and half of its width.
    private val lefts: IntArray
    private val tops: IntArray
    private val rights: IntArray
    private val bottoms: IntArray
    private val margins: DoubleArray

    // Around the ink, after the last change given to [show].
    var left = 0.0
        private set

    var top = 0.0
        private set

    var right = 0.0
        private set

    var bottom = 0.0
        private set

    // The same before any change.
    private val firstLeft: Double
    private val firstTop: Double
    private val firstRight: Double
    private val firstBottom: Double

    init {
        val inked = strokes.map { it.stroke }.filter { it.points.size > 0 }
        val points = inked.map { it.points }
        lefts = IntArray(points.size) { i -> points[i].run { (0 until size).minOf { x(it) } } }
        tops = IntArray(points.size) { i -> points[i].run { (0 until size).minOf { y(it) } } }
        rights = IntArray(points.size) { i -> points[i].run { (0 until size).maxOf { x(it) } } }
        bottoms = IntArray(points.size) { i -> points[i].run { (0 until size).maxOf { y(it) } } }
        margins = DoubleArray(inked.size) { inked[it].width / 2.0 }
        show(Similarity())
        firstLeft = left
        firstTop = top
        firstRight = right
        firstBottom = bottom
    }

    /** Computes the place of the ink after a [change] without a turn. */
    fun show(change: Similarity) {
        left = change.x + lowest(lefts, change.a)
        top = change.y + lowest(tops, change.a)
        right = change.x + highest(rights, change.a)
        bottom = change.y + highest(bottoms, change.a)
    }

    private fun lowest(places: IntArray, scale: Double): Double {
        var lowest = Double.POSITIVE_INFINITY
        for (i in places.indices) lowest = minOf(lowest, places[i] * scale - margins[i])
        return lowest
    }

    private fun highest(places: IntArray, scale: Double): Double {
        var highest = Double.NEGATIVE_INFINITY
        for (i in places.indices) highest = maxOf(highest, places[i] * scale + margins[i])
        return highest
    }

    /**
     * Sets [change] to a resize as if the [corner] had moved this far. Points that are all at the
     * same place have no size: they stay as they are.
     */
    fun resize(corner: SelectionHandle, dx: Int, dy: Int, change: Similarity) {
        if (margins.isEmpty()) return
        val pointsLeft = lefts.min().toDouble()
        val pointsTop = tops.min().toDouble()
        val pointsRight = rights.max().toDouble()
        val pointsBottom = bottoms.max().toDouble()
        // Only the part on the page counts, like for the frame.
        var diagonalX = pointsRight.coerceIn(0.0, pageWidth) - pointsLeft.coerceIn(0.0, pageWidth)
        var diagonalY = pointsBottom.coerceIn(0.0, pageHeight) - pointsTop.coerceIn(0.0, pageHeight)
        if (!corner.isRight) diagonalX = -diagonalX
        if (!corner.isBottom) diagonalY = -diagonalY
        val square = diagonalX * diagonalX + diagonalY * diagonalY
        var scale = if (square == 0.0) 1.0 else 1 + (dx * diagonalX + dy * diagonalY) / square
        val longest = maxOf(pointsRight - pointsLeft, pointsBottom - pointsTop)
        val min = if (longest <= MIN_SIDE) 1.0 else MIN_SIDE / longest
        scale = scale.coerceAtLeast(min)
        set(change, scale, corner)
        // Making them smaller hides none of them.
        if (scale <= 1 || fits(change, corner)) return
        var fitting = 1.0
        repeat(SEARCH_STEPS) {
            val middle = (fitting + scale) / 2
            set(change, middle, corner)
            if (fits(change, corner)) fitting = middle else scale = middle
        }
        set(change, fitting, corner)
    }

    /** The opposite edges of the ink stay in place, or the edges of the page that cut it. */
    private fun set(change: Similarity, scale: Double, corner: SelectionHandle) {
        val x =
            when {
                corner.isRight -> if (firstLeft < 0) 0.0 else firstLeft - lowest(lefts, scale)
                firstRight > pageWidth -> pageWidth * (1 - scale)
                else -> firstRight - highest(rights, scale)
            }
        val y =
            when {
                corner.isBottom -> if (firstTop < 0) 0.0 else firstTop - lowest(tops, scale)
                firstBottom > pageHeight -> pageHeight * (1 - scale)
                else -> firstBottom - highest(bottoms, scale)
            }
        change.setScale(scale, 0.0, 0.0)
        change.moveBy(x, y)
        show(change)
    }

    /** After [show]: not larger than the page, and no stroke is hidden. */
    private fun fits(change: Similarity, corner: SelectionHandle) =
        right - left <= maxOf(pageWidth, firstRight - firstLeft) &&
            bottom - top <= maxOf(pageHeight, firstBottom - firstTop) &&
            limits.allow(change, corner)
}
