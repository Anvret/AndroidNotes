package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.StrokeTool

/**
 * Whether the ink of a stroke is touched. Behind an interface because the real one, [InkHitTest],
 * needs the native library of ink.
 */
fun interface StrokeHitTest {
    /**
     * Whether [area], which is not empty, touches the ink of [shape]. Must not allocate. One thread
     * at a time.
     */
    fun touches(shape: StrokeShape, area: TipArea): Boolean

    /** Runs [preparation] off the main thread, after those given before. */
    fun prepare(preparation: HitPreparation) = Unit
}

/**
 * Computes ahead what the strokes of a page need to be measured, those in [first] before the
 * others. It can be canceled at any time, and then ends at the next stroke.
 *
 * @param onlyTool ignores the strokes of the other tools, unless it is null
 */
class HitPreparation(
    val ink: PageInk,
    private val first: MmBox,
    private val onlyTool: StrokeTool?,
) {
    /** Set by the main thread. */
    @Volatile var isCanceled = false

    /** Gives the strokes one by one to [compute]. On a worker. */
    fun forEachStroke(compute: (StrokeShape) -> Unit) {
        for (isFirst in listOf(true, false)) {
            for (stroke in ink.strokes) {
                if (isCanceled) return
                if (!stroke.isTarget(onlyTool)) continue
                if (stroke.shape.bounds.intersects(first) == isFirst) compute(stroke.shape)
            }
        }
    }
}

/** Whether a tool limited to the strokes of [onlyTool], unless it is null, can act on it. */
fun PageStroke.isTarget(onlyTool: StrokeTool?): Boolean =
    stroke.deletedAt == null && (onlyTool == null || stroke.tool == onlyTool)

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
    private val area = TipArea()

    /** Those near the path, not found yet. */
    private val candidates = ArrayList<PageStroke>()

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
     * Adds to [found] the strokes of [ink] that the tip touches, except the deleted ones, in no
     * special order. Only what is on the page counts, for the tip and for the ink: a stroke cut by
     * the edge is only touched where it shows.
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
            if (!stroke.isTarget(onlyTool)) continue
            if (stroke.shape.bounds.intersects(left, top, right, bottom)) candidates += stroke
        }
        // A single point is a path from itself to itself.
        for (to in minOf(1, size - 1) until size) {
            if (candidates.isEmpty()) return
            val from = maxOf(0, to - 1)
            area.set(xs[from], ys[from], xs[to], ys[to], radius, page)
            if (area.size > 0) takeTouched(hitTest, found)
        }
        candidates.clear()
    }

    private fun takeTouched(hitTest: StrokeHitTest, found: MutableList<PageStroke>) {
        for (index in candidates.indices.reversed()) {
            val stroke = candidates[index]
            val isNear =
                stroke.shape.bounds.intersects(area.left, area.top, area.right, area.bottom)
            if (!isNear || !hitTest.touches(stroke.shape, area)) continue
            found += stroke
            candidates.removeAt(index)
        }
    }

    private companion object {
        /** More than the points of one event. */
        const val INITIAL_CAPACITY = 64
    }
}
