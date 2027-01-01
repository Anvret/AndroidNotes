package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize

/** Less than this, in square millimeters, the image only touches the edge of the page. */
private const val MIN_AREA = 1e-6

/**
 * What shows of an image on its [page][PageSize]: its crop, turned, and cut at the edges of the
 * page. It is a convex polygon, in millimeters.
 */
class VisibleImage(image: PageImage, page: PageSize) {
    // The corners, clockwise on screen.
    private var xs: DoubleArray
    private var ys: DoubleArray

    /** Whether all of the image is hidden beyond the edges of the page. */
    val isEmpty: Boolean

    /** A point inside. */
    val insideX: Float
    val insideY: Float

    init {
        val radians = image.rotation.toDouble()
        val halfWidth = image.visibleWidth / 2
        val halfHeight = image.visibleHeight / 2
        val cornersX = doubleArrayOf(-halfWidth, halfWidth, halfWidth, -halfWidth)
        val cornersY = doubleArrayOf(-halfHeight, -halfHeight, halfHeight, halfHeight)
        xs =
            DoubleArray(4) {
                mm(image.visibleCenterX + turnedX(radians, cornersX[it], cornersY[it]))
            }
        ys =
            DoubleArray(4) {
                mm(image.visibleCenterY + turnedY(radians, cornersX[it], cornersY[it]))
            }
        keep { x, _ -> x }
        keep { x, _ -> page.widthMm - x }
        keep { _, y -> y }
        keep { _, y -> page.heightMm - y }
        isEmpty = area() < MIN_AREA
        insideX = if (isEmpty) 0f else xs.average().toFloat()
        insideY = if (isEmpty) 0f else ys.average().toFloat()
    }

    private fun mm(micrometers: Double) = micrometers / MICROMETERS_PER_MM

    /** Cuts off what is where [distance] is negative. */
    private inline fun keep(distance: (x: Double, y: Double) -> Double) {
        val keptX = ArrayList<Double>(xs.size + 1)
        val keptY = ArrayList<Double>(xs.size + 1)
        for (index in xs.indices) {
            val next = (index + 1) % xs.size
            val here = distance(xs[index], ys[index])
            val there = distance(xs[next], ys[next])
            if (here >= 0) {
                keptX += xs[index]
                keptY += ys[index]
            }
            if ((here > 0 && there < 0) || (here < 0 && there > 0)) {
                val share = here / (here - there)
                keptX += xs[index] + (xs[next] - xs[index]) * share
                keptY += ys[index] + (ys[next] - ys[index]) * share
            }
        }
        xs = keptX.toDoubleArray()
        ys = keptY.toDoubleArray()
    }

    private fun area(): Double {
        var twice = 0.0
        for (index in xs.indices) {
            val next = (index + 1) % xs.size
            twice += xs[index] * ys[next] - xs[next] * ys[index]
        }
        return twice / 2
    }

    /** Whether a line passes over it, or is entirely on it. */
    fun touches(fromX: Float, fromY: Float, toX: Float, toY: Float): Boolean {
        if (isEmpty) return false
        // The part of the line on the right side of every edge, as shares of its length.
        var start = 0.0
        var end = 1.0
        for (index in xs.indices) {
            val from = inside(index, fromX, fromY)
            val to = inside(index, toX, toY)
            if (from < 0 && to < 0) return false
            if (from < 0) start = maxOf(start, from / (from - to))
            if (to < 0) end = minOf(end, from / (from - to))
        }
        return start <= end
    }

    /** Whether the point is on it, its edges included. */
    fun contains(x: Float, y: Float): Boolean {
        if (isEmpty) return false
        for (index in xs.indices) if (inside(index, x, y) < 0) return false
        return true
    }

    /** Positive on the side of the edge where the image is. */
    private fun inside(edge: Int, x: Float, y: Float): Double {
        val next = (edge + 1) % xs.size
        return (xs[next] - xs[edge]) * (y - ys[edge]) - (ys[next] - ys[edge]) * (x - xs[edge])
    }
}
