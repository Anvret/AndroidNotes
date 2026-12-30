package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.StrokeTool

/**
 * Whether the ink of a stroke is touched. Behind an interface because the real one, [InkHitTest],
 * needs the native library of ink.
 */
fun interface StrokeHitTest {
    /**
     * Whether a round tip touches [shape] on its way from one point to another, both included. In
     * millimeters on the page. Must not allocate. Main thread only.
     */
    fun touches(
        shape: StrokeShape,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        radius: Float,
    ): Boolean

    /** Computes ahead, off the main thread, what the strokes of [ink] need. */
    fun prepare(ink: PageInk) = Unit
}

/**
 * The path of a round tip on a page, in millimeters. Used again for every event: it only allocates
 * when it is longer than ever before.
 */
class TipPath {
    private var xs = FloatArray(INITIAL_CAPACITY)
    private var ys = FloatArray(INITIAL_CAPACITY)
    private var left = 0f
    private var top = 0f
    private var right = 0f
    private var bottom = 0f

    var radius = 0f
        private set

    var size = 0
        private set

    fun start(radius: Float) {
        this.radius = radius
        size = 0
        left = Float.POSITIVE_INFINITY
        top = Float.POSITIVE_INFINITY
        right = Float.NEGATIVE_INFINITY
        bottom = Float.NEGATIVE_INFINITY
    }

    fun add(x: Float, y: Float) {
        if (size == xs.size) {
            xs = xs.copyOf(size * 2)
            ys = ys.copyOf(size * 2)
        }
        xs[size] = x
        ys[size] = y
        size++
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x)
        bottom = maxOf(bottom, y)
    }

    /**
     * Adds to [found] the strokes of [ink] that the tip touches, except the deleted ones. A stroke
     * cut by the edge of its page is only touched where it shows.
     *
     * @param onlyTool ignores the strokes of the other tools, unless it is null
     */
    fun findTouched(
        ink: PageInk,
        page: PageSize,
        hitTest: StrokeHitTest,
        onlyTool: StrokeTool?,
        found: MutableList<PageStroke>,
    ) {
        val left = maxOf(left - radius, 0f)
        val top = maxOf(top - radius, 0f)
        val right = minOf(right + radius, page.widthMm)
        val bottom = minOf(bottom + radius, page.heightMm)
        // Beside the page.
        if (left >= right || top >= bottom) return
        val strokes = ink.strokes
        // By index: this runs for every event, over all the strokes of the page.
        for (index in strokes.indices) {
            val stroke = strokes[index]
            if (stroke.stroke.deletedAt != null) continue
            if (onlyTool != null && stroke.stroke.tool != onlyTool) continue
            val shape = stroke.shape
            if (!shape.bounds.intersects(left, top, right, bottom)) continue
            if (touches(shape, page, hitTest)) found += stroke
        }
    }

    private fun touches(shape: StrokeShape, page: PageSize, hitTest: StrokeHitTest): Boolean {
        // A single point is a path from itself to itself.
        for (to in minOf(1, size - 1) until size) {
            val from = maxOf(0, to - 1)
            val fromX = xs[from]
            val fromY = ys[from]
            val toX = xs[to]
            val toY = ys[to]
            val isNear =
                shape.bounds.intersects(
                    maxOf(minOf(fromX, toX) - radius, 0f),
                    maxOf(minOf(fromY, toY) - radius, 0f),
                    minOf(maxOf(fromX, toX) + radius, page.widthMm),
                    minOf(maxOf(fromY, toY) + radius, page.heightMm),
                )
            if (isNear && hitTest.touches(shape, fromX, fromY, toX, toY, radius)) return true
        }
        return false
    }

    private companion object {
        /** More than the points of one event. */
        const val INITIAL_CAPACITY = 64
    }
}
