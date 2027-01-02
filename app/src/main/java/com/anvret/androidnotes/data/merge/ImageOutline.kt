package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** In micrometers: what the rounding of the place and of the rotation can move. */
private const val ROUNDING = 1.0

/** A convex polygon in micrometers, for example the visible part of an image. */
internal class Outline private constructor(private val x: DoubleArray, private val y: DoubleArray) {
    /** The part of this one that is on a page, or null if there is none. */
    fun on(page: PageSize): Outline? = clip { x, _ ->
        x
    }
        .clip { x, _ -> page.widthMm * 1_000.0 - x }
        .clip { _, y -> y }
        .clip { _, y -> page.heightMm * 1_000.0 - y }
        .takeIf { it.hasArea() }

    fun fitsOn(page: PageSize): Boolean =
        x.indices.all {
            x[it] >= -ROUNDING &&
                y[it] >= -ROUNDING &&
                x[it] <= page.widthMm * 1_000.0 + ROUNDING &&
                y[it] <= page.heightMm * 1_000.0 + ROUNDING
        }

    /** Keeps what is on the side of a line where [distance] is positive. */
    private inline fun clip(distance: (Double, Double) -> Double): Outline {
        val clippedX = ArrayList<Double>(x.size + 1)
        val clippedY = ArrayList<Double>(x.size + 1)
        for (index in x.indices) {
            val next = (index + 1) % x.size
            val from = distance(x[index], y[index])
            val to = distance(x[next], y[next])
            if (from >= 0) {
                clippedX += x[index]
                clippedY += y[index]
            }
            if ((from < 0) != (to < 0)) {
                val share = from / (from - to)
                clippedX += x[index] + (x[next] - x[index]) * share
                clippedY += y[index] + (y[next] - y[index]) * share
            }
        }
        return Outline(clippedX.toDoubleArray(), clippedY.toDoubleArray())
    }

    /** False for what is thinner than the rounding, along an edge. */
    private fun hasArea(): Boolean {
        if (x.size < 3) return false
        var area = 0.0
        var length = 0.0
        for (index in x.indices) {
            val next = (index + 1) % x.size
            area += (x[index] - x[0]) * (y[next] - y[0]) - (x[next] - x[0]) * (y[index] - y[0])
            length += abs(x[next] - x[index]) + abs(y[next] - y[index])
        }
        // Twice the area, over about twice the length.
        return abs(area) > length * ROUNDING
    }

    companion object {
        /** What shows of an image on a page without edges. */
        fun of(image: PageImage): Outline {
            val left = (image.crop.left - 0.5) * image.width
            val right = (image.crop.right - 0.5) * image.width
            val top = (image.crop.top - 0.5) * image.height
            val bottom = (image.crop.bottom - 0.5) * image.height
            val cornersX = doubleArrayOf(left, right, right, left)
            val cornersY = doubleArrayOf(top, top, bottom, bottom)
            val cos = cos(image.rotation.toDouble())
            val sin = sin(image.rotation.toDouble())
            return Outline(
                DoubleArray(4) { image.centerX + cornersX[it] * cos - cornersY[it] * sin },
                DoubleArray(4) { image.centerY + cornersX[it] * sin + cornersY[it] * cos },
            )
        }
    }
}
