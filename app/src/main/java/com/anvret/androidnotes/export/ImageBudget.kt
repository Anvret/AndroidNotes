package com.anvret.androidnotes.export

import kotlin.math.sqrt

/** 200 dots per inch: sharp on paper. */
internal const val IMAGE_PIXELS_PER_MM = 200 / 25.4f

/** Enough for about 25 full pages of photos at this resolution. */
private const val MAX_BYTES = 384L * 1024 * 1024

/**
 * The memory for the images of a PDF, which Android keeps until the file is written. Shared between
 * the [pages], so that a long notebook full of photos is exported less sharp rather than not at
 * all. What a page does not use goes to the next ones.
 */
internal class ImageBudget(private var pages: Int, private var bytes: Long = MAX_BYTES) {
    /**
     * To call once per page, in order.
     *
     * @param wanted the memory of its images at full resolution
     * @return how much to reduce their width and height, at most 1
     */
    fun scaleOfPage(wanted: Long): Float {
        val share = bytes / maxOf(1, pages)
        pages--
        if (wanted <= share) {
            bytes -= wanted
            return 1f
        }
        bytes -= share
        return sqrt(share.toDouble() / wanted).toFloat()
    }
}
