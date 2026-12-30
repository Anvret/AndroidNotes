package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize

/** A point of a page, in millimeters. */
class MmPoint(val x: Float, val y: Float)

/**
 * One point of each part of the stroke that shows on the page. A stroke that leaves the page and
 * comes back has several. There is none if all its ink is hidden beyond the edges.
 */
fun StrokeShape.visibleParts(page: PageSize): List<MmPoint> {
    val points = stroke.points
    // The ink shows as soon as the line is this close to the page.
    val reach = stroke.width / MICROMETERS_PER_MM / 2
    val parts = ArrayList<MmPoint>(1)
    val clip = SegmentClip()
    // Whether the part of the last segment goes on.
    var isOpen = false
    // A single point is a line from itself to itself.
    for (to in minOf(1, points.size - 1) until points.size) {
        val from = maxOf(0, to - 1)
        val fromX = points.x(from) / MICROMETERS_PER_MM
        val fromY = points.y(from) / MICROMETERS_PER_MM
        val toX = points.x(to) / MICROMETERS_PER_MM
        val toY = points.y(to) / MICROMETERS_PER_MM
        val isVisible = clip.set(fromX, fromY, toX, toY, page, reach)
        if (isVisible && !(isOpen && clip.start == 0f)) {
            parts +=
                MmPoint(
                    (fromX + (toX - fromX) * clip.start).coerceIn(0f, page.widthMm),
                    (fromY + (toY - fromY) * clip.start).coerceIn(0f, page.heightMm),
                )
        }
        isOpen = isVisible && clip.end == 1f
    }
    return parts
}

/** The part of a segment within [set]'s `reach` of a page, as shares of its length. */
private class SegmentClip {
    var start = 0f
        private set

    var end = 0f
        private set

    /** Returns false if nothing is left. */
    fun set(
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        page: PageSize,
        reach: Float,
    ): Boolean {
        start = 0f
        end = 1f
        return cut(fromX, toX - fromX, -reach, page.widthMm + reach) &&
            cut(fromY, toY - fromY, -reach, page.heightMm + reach)
    }

    private fun cut(from: Float, length: Float, low: Float, high: Float): Boolean {
        if (length == 0f) return from in low..high
        val toLow = (low - from) / length
        val toHigh = (high - from) / length
        start = maxOf(start, minOf(toLow, toHigh))
        end = minOf(end, maxOf(toLow, toHigh))
        return start <= end
    }
}
