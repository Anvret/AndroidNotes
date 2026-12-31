package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokePoints
import kotlin.math.roundToInt

/** Enough for about 4 seconds of writing before the arrays have to grow. */
private const val INITIAL_CAPACITY = 1024

private const val MICROMETERS_PER_MM_EXACT = 1000.0
private const val HALF_PI = (Math.PI / 2).toFloat()
private const val TWO_PI = (Math.PI * 2).toFloat()

/**
 * Keeps the real points of the stroke being drawn, converted to page units as they arrive. Ink is
 * given these same points, so what is saved is exactly what was seen.
 *
 * It is used again for every stroke. Nothing here allocates, except when a stroke is longer than
 * all those before it. Main thread only.
 */
class StrokeRecorder(initialCapacity: Int = INITIAL_CAPACITY) {
    private var xs = IntArray(initialCapacity)
    private var ys = IntArray(initialCapacity)
    private var ts = IntArray(initialCapacity)
    private var pressures = FloatArray(initialCapacity)
    private var tilts = FloatArray(initialCapacity)
    private var orientations = FloatArray(initialCapacity)

    // Where the page was when the stroke started. It stays the reference until the pen is up.
    private var leftPx = 0f
    private var topPx = 0f
    private var micrometersPerPx = 1.0
    private var startMs = 0L

    var size = 0
        private set

    /** Forgets the last stroke. The page has its top left corner at [leftPx], [topPx]. */
    fun start(leftPx: Float, topPx: Float, pixelsPerMm: Double, timeMs: Long) {
        size = 0
        this.leftPx = leftPx
        this.topPx = topPx
        micrometersPerPx = MICROMETERS_PER_MM_EXACT / pixelsPerMm
        startMs = timeMs
    }

    /**
     * Adds a point, in view pixels. Returns false when it is dropped: ink refuses the same place
     * twice at the same time, and time never goes back.
     *
     * @param orientation as Android gives it: from -π to π, 0 when the stylus points up
     */
    fun add(
        xPx: Float,
        yPx: Float,
        timeMs: Long,
        pressure: Float,
        tilt: Float,
        orientation: Float,
    ): Boolean {
        if (!xPx.isFinite() || !yPx.isFinite()) return false
        val x = pageX(xPx)
        val y = pageY(yPx)
        val t = strokeTime(timeMs).coerceAtLeast(if (size == 0) 0 else ts[size - 1])
        if (!isNew(x, y, t)) return false
        if (size == xs.size) grow()
        xs[size] = x
        ys[size] = y
        ts[size] = t
        pressures[size] = if (pressure.isFinite()) pressure.coerceIn(0f, 1f) else 0f
        tilts[size] = if (tilt.isFinite()) tilt.coerceIn(0f, HALF_PI) else 0f
        orientations[size] = if (orientation.isFinite()) inkOrientation(orientation) else 0f
        size++
        return true
    }

    /**
     * Ends the stroke where it is, without an event of the stylus: its last point again, always a
     * bit later, because ink refuses the same place twice at the same time.
     */
    fun end(timeMs: Long) {
        if (size == 0) return
        if (size == xs.size) grow()
        val last = size - 1
        xs[size] = xs[last]
        ys[size] = ys[last]
        ts[size] = strokeTime(timeMs).coerceAtLeast(ts[last] + 1)
        pressures[size] = pressures[last]
        tilts[size] = tilts[last]
        orientations[size] = orientations[last]
        size++
    }

    /** In micrometers on the page, for a view pixel. */
    fun pageX(xPx: Float): Int = ((xPx - leftPx) * micrometersPerPx).roundToInt()

    fun pageY(yPx: Float): Int = ((yPx - topPx) * micrometersPerPx).roundToInt()

    /** In milliseconds since the stroke started. */
    fun strokeTime(timeMs: Long): Int = (timeMs - startMs).toInt()

    fun x(index: Int): Int = xs[index]

    fun y(index: Int): Int = ys[index]

    fun t(index: Int): Int = ts[index]

    fun pressure(index: Int): Float = pressures[index]

    /** Whether the stroke is only a tap: at most [timeMs] long, in a box smaller than [slopPx]. */
    fun isTap(slopPx: Float, timeMs: Int): Boolean =
        size == 0 || (ts[size - 1] <= timeMs && extentPx() < slopPx)

    /** The longest side of the box around the points, in view pixels. */
    private fun extentPx(): Float {
        var left = xs[0]
        var right = left
        var top = ys[0]
        var bottom = top
        for (index in 1 until size) {
            left = minOf(left, xs[index])
            right = maxOf(right, xs[index])
            top = minOf(top, ys[index])
            bottom = maxOf(bottom, ys[index])
        }
        return (maxOf(right - left, bottom - top) / micrometersPerPx).toFloat()
    }

    private fun isNew(x: Int, y: Int, t: Int) =
        size == 0 || x != xs[size - 1] || y != ys[size - 1] || t != ts[size - 1]

    fun toPoints(): StrokePoints =
        StrokePoints(
            xs.copyOf(size),
            ys.copyOf(size),
            ts.copyOf(size),
            pressures.copyOf(size),
            tilts.copyOf(size),
            orientations.copyOf(size),
        )

    private fun grow() {
        val capacity = xs.size * 2
        xs = xs.copyOf(capacity)
        ys = ys.copyOf(capacity)
        ts = ts.copyOf(capacity)
        pressures = pressures.copyOf(capacity)
        tilts = tilts.copyOf(capacity)
        orientations = orientations.copyOf(capacity)
    }
}

/** From Android's angle to the one of ink: 0 to 2π, 0 along the x axis, growing clockwise. */
private fun inkOrientation(orientation: Float): Float {
    val angle = (orientation + 2.5f * Math.PI.toFloat()).mod(TWO_PI)
    // The rounding of the remainder can reach the end of the range.
    return if (angle < TWO_PI) angle else 0f
}
