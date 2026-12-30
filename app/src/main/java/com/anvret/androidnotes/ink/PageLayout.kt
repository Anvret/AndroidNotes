package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize

/** Between two pages, and between the pages and the edges of the scrollable area. */
const val PAGE_GAP_MM = 8.0

/**
 * Pages one under the other, centered on a vertical axis. Everything is in millimeters: y starts at
 * the top of the scrollable area, x is the distance to the axis (negative on its left).
 */
class PageLayout(private val sizes: List<PageSize>) {
    private val tops = DoubleArray(sizes.size)

    /** The gaps around the pages included. */
    val widthMm: Double
    val heightMm: Double

    val pageCount: Int
        get() = sizes.size

    init {
        var y = PAGE_GAP_MM
        for ((index, size) in sizes.withIndex()) {
            tops[index] = y
            y += size.heightMm + PAGE_GAP_MM
        }
        heightMm = if (sizes.isEmpty()) 0.0 else y
        widthMm = if (sizes.isEmpty()) 0.0 else sizes.maxOf { it.widthMm } + 2 * PAGE_GAP_MM
    }

    fun topMm(index: Int): Double = tops[index]

    fun bottomMm(index: Int): Double = tops[index] + sizes[index].heightMm

    fun leftMm(index: Int): Double = -sizes[index].widthMm / 2.0

    /** The first page that ends below [yMm], or [pageCount] if there is none. */
    fun firstPageEndingBelow(yMm: Double): Int {
        var low = 0
        var high = pageCount
        while (low < high) {
            val middle = (low + high) / 2
            if (bottomMm(middle) > yMm) high = middle else low = middle + 1
        }
        return low
    }

    /** The page under a point, or [NO_PAGE] in the gaps and on the sides. */
    fun pageAt(xMm: Double, yMm: Double): Int {
        val index = firstPageEndingBelow(yMm)
        if (index == pageCount || yMm < topMm(index)) return NO_PAGE
        val left = leftMm(index)
        return if (xMm >= left && xMm < -left) index else NO_PAGE
    }

    companion object {
        const val NO_PAGE = -1
    }
}
