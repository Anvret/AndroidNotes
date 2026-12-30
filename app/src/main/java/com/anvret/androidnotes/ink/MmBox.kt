package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Similarity

/** A part of a page, in millimeters from its top left corner. */
data class MmBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(other: MmBox): Boolean =
        intersects(other.left, other.top, other.right, other.bottom)

    /** The same without a box, for what must not allocate. */
    fun intersects(left: Float, top: Float, right: Float, bottom: Float): Boolean =
        this.left < right && left < this.right && this.top < bottom && top < this.bottom

    /** What is in both, or null if nothing is. */
    fun intersection(other: MmBox): MmBox? =
        if (!intersects(other)) null
        else {
            MmBox(
                maxOf(left, other.left),
                maxOf(top, other.top),
                minOf(right, other.right),
                minOf(bottom, other.bottom),
            )
        }

    fun grownBy(margin: Float) = MmBox(left - margin, top - margin, right + margin, bottom + margin)

    /** Around this box after [change], which is in millimeters. */
    fun changedBy(change: Similarity): MmBox {
        val x1 = change.mapX(left.toDouble(), top.toDouble())
        val x2 = change.mapX(right.toDouble(), top.toDouble())
        val x3 = change.mapX(left.toDouble(), bottom.toDouble())
        val x4 = change.mapX(right.toDouble(), bottom.toDouble())
        val y1 = change.mapY(left.toDouble(), top.toDouble())
        val y2 = change.mapY(right.toDouble(), top.toDouble())
        val y3 = change.mapY(left.toDouble(), bottom.toDouble())
        val y4 = change.mapY(right.toDouble(), bottom.toDouble())
        return MmBox(
            minOf(minOf(x1, x2), minOf(x3, x4)).toFloat(),
            minOf(minOf(y1, y2), minOf(y3, y4)).toFloat(),
            maxOf(maxOf(x1, x2), maxOf(x3, x4)).toFloat(),
            maxOf(maxOf(y1, y2), maxOf(y3, y4)).toFloat(),
        )
    }

    companion object {
        /** Touches nothing. */
        val EMPTY =
            MmBox(
                Float.POSITIVE_INFINITY,
                Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
            )
    }
}
