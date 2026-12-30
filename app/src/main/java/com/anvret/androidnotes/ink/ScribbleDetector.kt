package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What makes a stroke a scribble to erase, all in one place to tune it. When in doubt, a stroke is
 * ordinary ink: missing a scribble costs less than deleting notes. First its own shape, then what
 * it goes over: filling a shape gives the same zigzag, but over nothing.
 *
 * A pass is one way of the zigzag, so 4 back-and-forths are 8 passes.
 */
private object ScribbleLimits {
    /** One less than 4 back-and-forths. Below, it may be a crossed-out word. */
    const val MIN_PASSES = 7

    /** Beyond, it is more likely the shading of an area. */
    const val MAX_PASSES = 24

    /** The median length of the passes. Letters of normal writing are smaller. */
    const val MIN_PASS_MM = 5.0

    /** Every pass, compared with the median one. */
    const val MIN_PASS_RATIO = 0.5

    /**
     * How far apart the middles of two passes in a row are, compared with their length. The loops
     * of "lll" and the legs of "www" are wider, however large or slanted they are written. One pass
     * out of four may be too: in "mmm", every other one is.
     */
    const val MAX_GAP_RATIO = 0.16
    const val GAP_RANK = 0.75

    /** Across the passes. Below, it is a line drawn several times to make it thicker. */
    const val MIN_SPREAD_MM = 2.5

    /** The same, compared with the length of the passes. Below, it is a thick underline. */
    const val MIN_SPREAD_RATIO = 0.1

    /** The length of the passes, compared with that of the whole stroke. */
    const val MIN_STRAIGHTNESS = 0.8

    /** The mean time of a pass. Careful hatching is slower. */
    const val MAX_PASS_MS = 200.0

    /** Points closer than this to the last one say more about the hand than about the stroke. */
    const val STEP_MM = 0.5

    /** The pen turns back once it went this far the other way. */
    const val TURN_MM = 1.5

    /**
     * The middle part of a pass, which counts as going over ink. At its ends there may be the
     * outline of a shape being filled, or what a spring is attached to.
     */
    const val MIDDLE_SHARE = 0.6

    /** So many passes in a row over one stroke. The edge of a shape being filled gets 1 or 2. */
    const val MIN_PASSES_OVER_STROKE = 3

    /** Or so many in a row over any ink, for example small letters. */
    const val MIN_PASSES_OVER_INK = 5

    /** A stroke up to twice this width is a line: a pass must cross it, not only touch it. */
    const val LINE_HALF_WIDTH_MM = 0.5
}

/** What [ScribbleLimits] are compared with. */
class ScribbleMeasures(
    val passes: Int,
    val medianPassMm: Double,
    /** The shortest pass, compared with the median one. */
    val shortestPassRatio: Double,
    val gapRatio: Double,
    val spreadMm: Double,
    val straightness: Double,
    val passMs: Double,
    val scribble: Scribble,
) {
    /** A tight zigzag, however large, long or slow. Shading is one too. */
    val isZigzag: Boolean
        get() =
            passes >= ScribbleLimits.MIN_PASSES &&
                shortestPassRatio >= ScribbleLimits.MIN_PASS_RATIO &&
                gapRatio <= ScribbleLimits.MAX_GAP_RATIO &&
                straightness >= ScribbleLimits.MIN_STRAIGHTNESS

    val isScribble: Boolean
        get() =
            isZigzag &&
                passes <= ScribbleLimits.MAX_PASSES &&
                medianPassMm >= ScribbleLimits.MIN_PASS_MM &&
                spreadMm >= ScribbleLimits.MIN_SPREAD_MM &&
                spreadMm >= ScribbleLimits.MIN_SPREAD_RATIO * medianPassMm &&
                passMs <= ScribbleLimits.MAX_PASS_MS

    override fun toString(): String =
        "passes=$passes length=%.1f shortest=%.2f gap=%.2f spread=%.1f straight=%.2f ms=%.0f"
            .format(medianPassMm, shortestPassRatio, gapRatio, spreadMm, straightness, passMs)
}

/**
 * A finished stroke that is a tight zigzag, in any direction, or null if it is not. It only looks
 * at the points on the page, in millimeters: the zoom changes nothing. Takes one walk or two along
 * the points.
 */
fun findScribble(points: StrokePoints): Scribble? =
    measureScribble(points)?.takeIf { it.isScribble }?.scribble

/** Null if the stroke does not even go back and forth. */
fun measureScribble(points: StrokePoints): ScribbleMeasures? {
    if (points.size == 0) return null
    val path = SteppedPath(points)
    // Nearly every stroke of normal writing stops here.
    if (path.lengthMm < ScribbleLimits.MIN_PASSES * ScribbleLimits.MIN_PASS_MM) return null
    path.turnToMainDirection()
    val turns = path.findTurns()
    var first = 0
    var last = turns.size - 2
    if (last - first < 2) return null
    fun length(pass: Int) = abs(path.along[turns[pass + 1]] - path.along[turns[pass]])
    val median = (first..last).map(::length).sorted().let { it[it.size / 2] }
    // The pen may land or be lifted in the middle of a pass.
    if (length(first) < ScribbleLimits.MIN_PASS_RATIO * median) first++
    if (length(last) < ScribbleLimits.MIN_PASS_RATIO * median) last--
    val passes = last - first + 1
    if (passes < 2) return null

    val lengths = (first..last).map(::length)
    val middles = (first..last).map { path.acrossAtMiddle(turns[it], turns[it + 1]) }
    val centers = (first..last).map { (path.along[turns[it]] + path.along[turns[it + 1]]) / 2 }
    // Not only across: slanted letters are close to one another in that direction.
    val gaps =
        (1 until passes)
            .map { hypot(middles[it] - middles[it - 1], centers[it] - centers[it - 1]) }
            .sorted()
    return ScribbleMeasures(
        passes = passes,
        medianPassMm = median,
        shortestPassRatio = lengths.min() / median,
        gapRatio = gaps[(ScribbleLimits.GAP_RANK * gaps.lastIndex).toInt()] / median,
        spreadMm = middles.max() - middles.min(),
        straightness = lengths.sum() / path.lengthMm,
        passMs = (path.t(turns[last + 1]) - path.t(turns[first])) / passes.toDouble(),
        scribble = Scribble((first..last).map { path.middleOf(turns[it], turns[it + 1]) }),
    )
}

/** Points in a row on the page, in millimeters. */
class PassLine(val xs: DoubleArray, val ys: DoubleArray)

/** A stroke with the shape of a scribble: the middle of each of its [passes], in order. */
class Scribble(private val passes: List<PassLine>) {
    /**
     * Whether it goes over one of these [strokes], and does not only fill the shape they draw, or
     * touch them by its edge. Can take a few milliseconds.
     */
    fun isOver(strokes: List<Stroke>): Boolean {
        val isOverInk = BooleanArray(passes.size)
        for (stroke in strokes) {
            // A second layer of shading goes over the first one, and must not erase it.
            if (measureScribble(stroke.points)?.isZigzag == true) continue
            val halfWidth = stroke.width / MICROMETERS_PER_MM.toDouble() / 2
            val reach = maxOf(0.0, halfWidth - ScribbleLimits.LINE_HALF_WIDTH_MM)
            var inRow = 0
            for ((index, pass) in passes.withIndex()) {
                if (pass.isNear(stroke.points, reach)) {
                    isOverInk[index] = true
                    inRow++
                    if (inRow >= ScribbleLimits.MIN_PASSES_OVER_STROKE) return true
                } else {
                    inRow = 0
                }
            }
        }
        var inRow = 0
        return isOverInk.any {
            inRow = if (it) inRow + 1 else 0
            inRow >= ScribbleLimits.MIN_PASSES_OVER_INK
        }
    }
}

/** Whether it comes within [reach] of the line through [points]. */
private fun PassLine.isNear(points: StrokePoints, reach: Double): Boolean {
    if (points.size == 0) return false
    val left = xs.min() - reach
    val right = xs.max() + reach
    val top = ys.min() - reach
    val bottom = ys.max() + reach
    fun x(index: Int) = points.x(index) / MICROMETERS_PER_MM.toDouble()
    fun y(index: Int) = points.y(index) / MICROMETERS_PER_MM.toDouble()
    // A single point is a line from itself to itself.
    for (to in minOf(1, points.size - 1) until points.size) {
        val from = maxOf(0, to - 1)
        val x1 = x(from)
        val y1 = y(from)
        val x2 = x(to)
        val y2 = y(to)
        if (maxOf(x1, x2) < left || minOf(x1, x2) > right) continue
        if (maxOf(y1, y2) < top || minOf(y1, y2) > bottom) continue
        for (index in 1 until xs.size) {
            val distance =
                segmentDistance(
                    x1,
                    y1,
                    x2,
                    y2,
                    xs[index - 1],
                    ys[index - 1],
                    xs[index],
                    ys[index],
                )
            if (distance <= reach) return true
        }
    }
    return false
}

/** Between the segments ab and cd. 0 if they cross. */
private fun segmentDistance(
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
    cx: Double,
    cy: Double,
    dx: Double,
    dy: Double,
): Double {
    // On which side of one segment each end of the other one is.
    val a = side(cx, cy, dx, dy, ax, ay)
    val b = side(cx, cy, dx, dy, bx, by)
    val c = side(ax, ay, bx, by, cx, cy)
    val d = side(ax, ay, bx, by, dx, dy)
    if (a * b < 0 && c * d < 0) return 0.0
    return minOf(
        minOf(
            pointDistance(ax, ay, cx, cy, dx, dy),
            pointDistance(bx, by, cx, cy, dx, dy),
        ),
        minOf(
            pointDistance(cx, cy, ax, ay, bx, by),
            pointDistance(dx, dy, ax, ay, bx, by),
        ),
    )
}

private fun side(ax: Double, ay: Double, bx: Double, by: Double, x: Double, y: Double) =
    (bx - ax) * (y - ay) - (by - ay) * (x - ax)

/** From a point to the segment ab. */
private fun pointDistance(
    x: Double,
    y: Double,
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
): Double {
    val dx = bx - ax
    val dy = by - ay
    val square = dx * dx + dy * dy
    val share =
        if (square == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / square).coerceIn(0.0, 1.0)
    return hypot(x - ax - share * dx, y - ay - share * dy)
}

/** The points of a stroke at least [ScribbleLimits.STEP_MM] apart, in millimeters. */
private class SteppedPath(private val points: StrokePoints) {
    private val kept = IntArray(points.size)
    private var size = 0

    /** Along the passes, once [turnToMainDirection] is called. Before, x. */
    val along = DoubleArray(points.size)

    /** Across the passes. Before, y. */
    private val across = DoubleArray(points.size)

    var lengthMm = 0.0
        private set

    // The direction of the moves, with the opposite ones counted together.
    private var cosSum = 0.0
    private var sinSum = 0.0

    /** The main direction, once [turnToMainDirection] is called. */
    private var cos = 1.0
    private var sin = 0.0

    init {
        for (index in 0 until points.size) {
            val x = points.x(index) / MICROMETERS_PER_MM.toDouble()
            val y = points.y(index) / MICROMETERS_PER_MM.toDouble()
            if (size > 0) {
                val dx = x - along[size - 1]
                val dy = y - across[size - 1]
                val step = hypot(dx, dy)
                if (step < ScribbleLimits.STEP_MM) continue
                lengthMm += step
                cosSum += (dx * dx - dy * dy) / step
                sinSum += 2 * dx * dy / step
            }
            kept[size] = index
            along[size] = x
            across[size] = y
            size++
        }
    }

    fun t(index: Int): Int = points.t(kept[index])

    fun turnToMainDirection() {
        val angle = atan2(sinSum, cosSum) / 2
        cos = cos(angle)
        sin = sin(angle)
        for (index in 0 until size) {
            val x = along[index]
            val y = across[index]
            along[index] = x * cos + y * sin
            across[index] = y * cos - x * sin
        }
    }

    /** The first point, those where the pen turns back, and the end of the last pass. */
    fun findTurns(): List<Int> {
        val turns = mutableListOf(0)
        var direction = 0
        /** The farthest point of the current pass. */
        var farthest = 0
        for (index in 1 until size) {
            val move = along[index] - along[farthest]
            if (direction == 0) {
                if (abs(move) < ScribbleLimits.TURN_MM) continue
                direction = if (move > 0) 1 else -1
                farthest = index
            } else if (move * direction >= 0) {
                farthest = index
            } else if (abs(move) >= ScribbleLimits.TURN_MM) {
                turns += farthest
                direction = -direction
                farthest = index
            }
        }
        if (direction != 0) turns += farthest
        return turns
    }

    /** The part of the pass between two turns that is not near its ends, as it is on the page. */
    fun middleOf(from: Int, to: Int): PassLine {
        val center = (along[from] + along[to]) / 2
        val reach = abs(along[to] - along[from]) / 2 * ScribbleLimits.MIDDLE_SHARE
        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()
        fun add(index: Int, share: Double) {
            val u = along[index - 1] + (along[index] - along[index - 1]) * share
            val v = across[index - 1] + (across[index] - across[index - 1]) * share
            xs += u * cos - v * sin
            ys += u * sin + v * cos
        }
        for (index in from + 1..to) {
            val start = along[index - 1]
            val move = along[index] - start
            if (move == 0.0) continue
            val one = (center - reach - start) / move
            val other = (center + reach - start) / move
            val enters = maxOf(0.0, minOf(one, other))
            val leaves = minOf(1.0, maxOf(one, other))
            if (enters > leaves) continue
            add(index, enters)
            add(index, leaves)
        }
        return PassLine(xs.toDoubleArray(), ys.toDoubleArray())
    }

    /** Where the pass between two turns is, across the passes, half way of its length. */
    fun acrossAtMiddle(from: Int, to: Int): Double {
        val middle = (along[from] + along[to]) / 2
        val isBefore = along[from] < middle
        var index = from + 1
        while (index < to && (along[index] < middle) == isBefore) index++
        val step = along[index] - along[index - 1]
        val share = if (step == 0.0) 0.0 else (middle - along[index - 1]) / step
        return across[index - 1] + (across[index] - across[index - 1]) * share
    }
}
