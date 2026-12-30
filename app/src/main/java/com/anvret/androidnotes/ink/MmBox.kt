package com.anvret.androidnotes.ink

/** A part of a page, in millimeters from its top left corner. */
data class MmBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(other: MmBox): Boolean =
        intersects(other.left, other.top, other.right, other.bottom)

    /** The same without a box, for what must not allocate. */
    fun intersects(left: Float, top: Float, right: Float, bottom: Float): Boolean =
        this.left < right && left < this.right && this.top < bottom && top < this.bottom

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
