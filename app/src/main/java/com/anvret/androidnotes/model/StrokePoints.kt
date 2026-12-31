package com.anvret.androidnotes.model

import kotlin.math.PI
import kotlin.math.roundToInt

private const val FULL_TURN = 2 * PI

/** One stylus sample. The optional values are null when the stylus did not report them. */
data class InputPoint(
    /** In micrometers from the left of the page. */
    val x: Int,
    /** In micrometers from the top of the page. */
    val y: Int,
    /** In milliseconds since the stroke started. */
    val t: Int,
    /** From 0 to 1. */
    val pressure: Float? = null,
    /** In radians: 0 is perpendicular to the screen, π/2 is flat on it. */
    val tilt: Float? = null,
    /** In radians: the direction in which the stylus leans. */
    val orientation: Float? = null,
)

/**
 * The input points of a stroke, immutable. They are kept in one primitive array per value, because
 * a page can hold thousands of strokes: read them with [x], [y] and [t] in loops, since [get]
 * allocates an [InputPoint].
 *
 * The public constructor copies the arrays, which must all have the same size.
 */
class StrokePoints
private constructor(
    private val pressures: FloatArray?,
    private val tilts: FloatArray?,
    private val orientations: FloatArray?,
    private val xs: IntArray,
    private val ys: IntArray,
    private val ts: IntArray,
) {
    constructor(
        x: IntArray,
        y: IntArray,
        t: IntArray,
        pressure: FloatArray? = null,
        tilt: FloatArray? = null,
        orientation: FloatArray? = null,
    ) : this(
        pressures = pressure?.copyOf(),
        tilts = tilt?.copyOf(),
        orientations = orientation?.copyOf(),
        xs = x.copyOf(),
        ys = y.copyOf(),
        ts = t.copyOf(),
    )

    init {
        require(
            ys.size == size &&
                ts.size == size &&
                (pressures == null || pressures.size == size) &&
                (tilts == null || tilts.size == size) &&
                (orientations == null || orientations.size == size),
        ) {
            "The values of a stroke must have the same size"
        }
    }

    val size: Int
        get() = xs.size

    val hasPressure: Boolean
        get() = pressures != null

    val hasTilt: Boolean
        get() = tilts != null

    val hasOrientation: Boolean
        get() = orientations != null

    /** In micrometers from the left of the page. */
    fun x(index: Int): Int = xs[index]

    /** In micrometers from the top of the page. */
    fun y(index: Int): Int = ys[index]

    /** In milliseconds since the stroke started. */
    fun t(index: Int): Int = ts[index]

    /** Fails unless [hasPressure]. */
    fun pressure(index: Int): Float = checkNotNull(pressures) { "No pressure" }[index]

    /** Fails unless [hasTilt]. */
    fun tilt(index: Int): Float = checkNotNull(tilts) { "No tilt" }[index]

    /** Fails unless [hasOrientation]. */
    fun orientation(index: Int): Float = checkNotNull(orientations) { "No orientation" }[index]

    /** The same points, all moved by this distance in micrometers. */
    fun movedBy(dx: Int, dy: Int): StrokePoints =
        with(IntArray(size) { xs[it] + dx }, IntArray(size) { ys[it] + dy })

    /** Other places for the same samples. Nothing is copied: what they share never changes. */
    private fun with(xs: IntArray, ys: IntArray, orientations: FloatArray? = this.orientations) =
        StrokePoints(pressures, tilts, orientations, xs, ys, ts)

    /**
     * The same points after [change], which is in micrometers. The stylus turns with them; its tilt
     * and its pressure stay the same.
     */
    fun changedBy(change: Similarity): StrokePoints {
        if (change.isMove) return movedBy(change.x.roundToInt(), change.y.roundToInt())
        val turn = change.radians
        return with(
            IntArray(size) { change.mapX(xs[it].toDouble(), ys[it].toDouble()).roundToInt() },
            IntArray(size) { change.mapY(xs[it].toDouble(), ys[it].toDouble()).roundToInt() },
            orientations?.let { old -> FloatArray(size) { turned(old[it], turn) } },
        )
    }

    /** From 0 to 2π, 2π excluded, like the orientations of ink. */
    private fun turned(orientation: Float, radians: Double): Float {
        val turned = (orientation + radians).mod(FULL_TURN).toFloat()
        return if (turned < FULL_TURN.toFloat()) turned else 0f
    }

    operator fun get(index: Int): InputPoint =
        InputPoint(
            x = xs[index],
            y = ys[index],
            t = ts[index],
            pressure = pressures?.get(index),
            tilt = tilts?.get(index),
            orientation = orientations?.get(index),
        )

    override fun equals(other: Any?): Boolean =
        this === other ||
            (other is StrokePoints &&
                xs.contentEquals(other.xs) &&
                ys.contentEquals(other.ys) &&
                ts.contentEquals(other.ts) &&
                pressures.contentEquals(other.pressures) &&
                tilts.contentEquals(other.tilts) &&
                orientations.contentEquals(other.orientations))

    override fun hashCode(): Int =
        31 * (31 * xs.contentHashCode() + ys.contentHashCode()) + ts.contentHashCode()

    override fun toString(): String = "StrokePoints(size=$size)"
}
