package com.anvret.androidnotes.ink

/** A part of a page, in millimeters from its top left corner. */
data class MmBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(other: MmBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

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
