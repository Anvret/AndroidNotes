package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import kotlin.math.hypot

/** A longer loop keeps one point out of two, as often as needed. */
private const val MAX_POINTS = 1024

/** The line of the loop has this half width when it is compared with the ink. */
private const val LINE_RADIUS_MM = 0.05f

/**
 * The loop drawn with the lasso on a page, in millimeters. It is closed by a straight line from its
 * end to its start. What it goes around several times, in the same direction, is inside too.
 *
 * It is used again for every gesture and never allocates while it is drawn. The number of points is
 * bounded, so finding the strokes takes a bounded time, however long the loop.
 */
class LassoLoop {
    private val xs = FloatArray(MAX_POINTS)
    private val ys = FloatArray(MAX_POINTS)
    private var stepMm = 0f

    // The box around it.
    private var left = 0f
    private var top = 0f
    private var right = 0f
    private var bottom = 0f
    private val line = TipArea()

    var size = 0
        private set

    /** The longest side of the box around it. */
    val extentMm: Float
        get() = if (size == 0) 0f else maxOf(right - left, bottom - top)

    fun x(index: Int): Float = xs[index]

    fun y(index: Int): Float = ys[index]

    /** Forgets the last loop. Points closer than [stepMm] to the last one are dropped. */
    fun start(stepMm: Float) {
        this.stepMm = stepMm
        size = 0
        left = Float.POSITIVE_INFINITY
        top = Float.POSITIVE_INFINITY
        right = Float.NEGATIVE_INFINITY
        bottom = Float.NEGATIVE_INFINITY
    }

    fun add(x: Float, y: Float) {
        if (size > 0 && hypot(x - xs[size - 1], y - ys[size - 1]) < stepMm) return
        if (size == MAX_POINTS) thin()
        xs[size] = x
        ys[size] = y
        size++
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x)
        bottom = maxOf(bottom, y)
    }

    private fun thin() {
        size /= 2
        for (index in 0 until size) {
            xs[index] = xs[index * 2]
            ys[index] = ys[index * 2]
        }
        stepMm *= 2
    }

    /** Whether the point is inside, by its winding number. */
    fun contains(x: Float, y: Float): Boolean {
        var winding = 0
        for (to in 0 until size) {
            val from = if (to == 0) size - 1 else to - 1
            val isAbove = ys[from] <= y
            if (isAbove == (ys[to] <= y)) continue
            val side = (xs[to] - xs[from]) * (y - ys[from]) - (x - xs[from]) * (ys[to] - ys[from])
            if (isAbove && side > 0) winding++
            if (!isAbove && side < 0) winding--
        }
        return winding != 0
    }

    /**
     * The strokes of [ink] that the loop selects, in drawing order. As for the eraser, only what
     * shows on the page counts: the ink hidden beyond its edges is neither touched nor left out.
     */
    fun findStrokes(
        ink: PageInk,
        page: PageSize,
        mode: LassoMode,
        hitTest: StrokeHitTest,
    ): List<PageStroke> {
        val left = maxOf(left, 0f)
        val top = maxOf(top, 0f)
        val right = minOf(right, page.widthMm)
        val bottom = minOf(bottom, page.heightMm)
        // Beside the page. A straight line is still a loop.
        if (size == 0 || left > right || top > bottom) return emptyList()
        return ink.strokes.filter {
            it.isTarget(onlyTool = null) &&
                it.shape.bounds.intersects(
                    left - LINE_RADIUS_MM,
                    top - LINE_RADIUS_MM,
                    right + LINE_RADIUS_MM,
                    bottom + LINE_RADIUS_MM,
                ) &&
                selects(it.shape, page, mode, hitTest)
        }
    }

    /**
     * Those of the [images] of a page that the loop selects, in the same order. As for the strokes,
     * only what shows counts: neither what is cropped out, nor what is beyond the page. A loop
     * drawn entirely inside an image selects none of it, so that notes written on a photo can be
     * selected alone. A locked image is never selected.
     */
    fun findImages(images: List<PageImage>, page: PageSize, mode: LassoMode): List<PageImage> {
        if (size == 0) return emptyList()
        return images.filter {
            it.deletedAt == null && !it.isLocked && selects(VisibleImage(it, page), mode)
        }
    }

    private fun selects(image: VisibleImage, mode: LassoMode): Boolean {
        if (image.isEmpty || isInside(image)) return false
        // Where the line does not touch it, it is entirely inside or entirely outside.
        val isTouched = touches(image)
        return when (mode) {
            LassoMode.TOUCHED -> isTouched || contains(image.insideX, image.insideY)
            LassoMode.ENCLOSED -> !isTouched && contains(image.insideX, image.insideY)
        }
    }

    /** Whether all of the loop is on the image: it is convex, so the lines between are too. */
    private fun isInside(image: VisibleImage): Boolean {
        for (index in 0 until size) if (!image.contains(xs[index], ys[index])) return false
        return true
    }

    private fun touches(image: VisibleImage): Boolean {
        for (to in 0 until size) {
            val from = if (to == 0) size - 1 else to - 1
            if (image.touches(xs[from], ys[from], xs[to], ys[to])) return true
        }
        return false
    }

    /**
     * Where its line does not touch a stroke, one point of each visible part tells whether that
     * part is inside. The comparison with the real ink is slower, so it comes last.
     */
    private fun selects(
        shape: StrokeShape,
        page: PageSize,
        mode: LassoMode,
        hitTest: StrokeHitTest,
    ): Boolean =
        when (mode) {
            LassoMode.TOUCHED ->
                shape.visibleParts(page).any { contains(it.x, it.y) } ||
                    touches(shape, page, hitTest)
            LassoMode.ENCLOSED -> {
                val parts = shape.visibleParts(page)
                parts.isNotEmpty() &&
                    parts.all { contains(it.x, it.y) } &&
                    !touches(shape, page, hitTest)
            }
        }

    /** Whether the line of the loop touches the visible ink of [shape]. */
    private fun touches(shape: StrokeShape, page: PageSize, hitTest: StrokeHitTest): Boolean {
        val bounds = shape.bounds
        for (to in 0 until size) {
            val from = if (to == 0) size - 1 else to - 1
            val isNear =
                bounds.intersects(
                    minOf(xs[from], xs[to]) - LINE_RADIUS_MM,
                    minOf(ys[from], ys[to]) - LINE_RADIUS_MM,
                    maxOf(xs[from], xs[to]) + LINE_RADIUS_MM,
                    maxOf(ys[from], ys[to]) + LINE_RADIUS_MM,
                )
            if (!isNear) continue
            line.set(xs[from], ys[from], xs[to], ys[to], LINE_RADIUS_MM, page)
            if (line.size > 0 && hitTest.touches(shape, line)) return true
        }
        return false
    }
}
