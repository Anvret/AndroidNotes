package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The round ends are drawn with this many sides each: at most 3.5% of the radius is lost. */
private const val END_SIDES = 6

/** The corners of both ends, and one more for each side of the page that cuts them. */
private const val MAX_CORNERS = 2 * (END_SIDES + 1) + 4

/** From one side of the tip to the other, by its front. */
private val END_COS =
    FloatArray(END_SIDES + 1) { cos(Math.PI * (it / END_SIDES.toDouble() - 0.5)).toFloat() }
private val END_SIN =
    FloatArray(END_SIDES + 1) { sin(Math.PI * (it / END_SIDES.toDouble() - 0.5)).toFloat() }

/**
 * What a round tip covers of a page on its way from one point to another, in millimeters: a convex
 * polygon, inside the real shape. Used again for every move, without allocating.
 */
class TipArea {
    private var xs = FloatArray(MAX_CORNERS)
    private var ys = FloatArray(MAX_CORNERS)

    // The result of a cut, then swapped with the two above.
    private var cutXs = FloatArray(MAX_CORNERS)
    private var cutYs = FloatArray(MAX_CORNERS)

    /** How many corners it has: 0 if the tip is beside the page. They always turn the same way. */
    var size = 0
        private set

    // The box around it.
    var left = 0f
        private set

    var top = 0f
        private set

    var right = 0f
        private set

    var bottom = 0f
        private set

    fun x(index: Int): Float = xs[index]

    fun y(index: Int): Float = ys[index]

    fun set(fromX: Float, fromY: Float, toX: Float, toY: Float, radius: Float, page: PageSize) {
        size = 0
        val length = hypot(toX - fromX, toY - fromY)
        val isMove = length > 0
        // The direction of the move. Any one if it stays in place.
        val directionX = if (isMove) (toX - fromX) / length * radius else radius
        val directionY = if (isMove) (toY - fromY) / length * radius else 0f
        addEnd(toX, toY, directionX, directionY, isMove)
        addEnd(fromX, fromY, -directionX, -directionY, isMove)
        cut(isX = true, sign = 1f, limit = 0f)
        cut(isX = true, sign = -1f, limit = page.widthMm)
        cut(isX = false, sign = 1f, limit = 0f)
        cut(isX = false, sign = -1f, limit = page.heightMm)
        measure()
    }

    /**
     * Half a disc, towards [directionX], [directionY]. In place, the other one has its last corner.
     */
    private fun addEnd(x: Float, y: Float, directionX: Float, directionY: Float, isMove: Boolean) {
        for (index in 0 until if (isMove) END_SIDES + 1 else END_SIDES) {
            xs[size] = x + directionX * END_COS[index] - directionY * END_SIN[index]
            ys[size] = y + directionY * END_COS[index] + directionX * END_SIN[index]
            size++
        }
    }

    /** Keeps the part where `sign * coordinate >= sign * limit`. */
    private fun cut(isX: Boolean, sign: Float, limit: Float) {
        val values = if (isX) xs else ys
        var kept = 0
        for (index in 0 until size) {
            val next = if (index + 1 == size) 0 else index + 1
            // How far inside.
            val here = sign * (values[index] - limit)
            val there = sign * (values[next] - limit)
            if (here >= 0) {
                cutXs[kept] = xs[index]
                cutYs[kept] = ys[index]
                kept++
            }
            if ((here > 0 && there < 0) || (here < 0 && there > 0)) {
                val share = here / (here - there)
                cutXs[kept] = if (isX) limit else xs[index] + (xs[next] - xs[index]) * share
                cutYs[kept] = if (isX) ys[index] + (ys[next] - ys[index]) * share else limit
                kept++
            }
        }
        val oldXs = xs
        val oldYs = ys
        xs = cutXs
        ys = cutYs
        cutXs = oldXs
        cutYs = oldYs
        size = kept
    }

    private fun measure() {
        left = Float.POSITIVE_INFINITY
        top = Float.POSITIVE_INFINITY
        right = Float.NEGATIVE_INFINITY
        bottom = Float.NEGATIVE_INFINITY
        for (index in 0 until size) {
            left = minOf(left, xs[index])
            top = minOf(top, ys[index])
            right = maxOf(right, xs[index])
            bottom = maxOf(bottom, ys[index])
        }
        // It only touches the edge of the page.
        if (left >= right || top >= bottom) size = 0
    }
}
