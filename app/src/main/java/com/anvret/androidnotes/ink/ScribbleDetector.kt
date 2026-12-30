package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokePoints
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What makes a stroke a scribble to erase, all in one place to tune it. When in doubt, a stroke is
 * ordinary ink: missing a scribble costs less than deleting notes.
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
     * How far apart two passes in a row are, compared with their length. The loops of "lll" and the
     * legs of "www" are wider, however large they are written. One pass out of four may be too: in
     * "mmm", every other one is.
     */
    const val MAX_GAP_RATIO = 0.16
    const val GAP_RANK = 0.75

    /** Across the passes. Below, it is a line drawn several times to make it thicker. */
    const val MIN_SPREAD_MM = 1.5

    /** The length of the passes, compared with that of the whole stroke. */
    const val MIN_STRAIGHTNESS = 0.8

    /** The mean time of a pass. Careful hatching is slower. */
    const val MAX_PASS_MS = 220.0

    /** Points closer than this to the last one say more about the hand than about the stroke. */
    const val STEP_MM = 0.5

    /** The pen turns back once it went this far the other way. */
    const val TURN_MM = 1.5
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
) {
    val isScribble: Boolean
        get() =
            passes in ScribbleLimits.MIN_PASSES..ScribbleLimits.MAX_PASSES &&
                medianPassMm >= ScribbleLimits.MIN_PASS_MM &&
                shortestPassRatio >= ScribbleLimits.MIN_PASS_RATIO &&
                gapRatio <= ScribbleLimits.MAX_GAP_RATIO &&
                spreadMm >= ScribbleLimits.MIN_SPREAD_MM &&
                straightness >= ScribbleLimits.MIN_STRAIGHTNESS &&
                passMs <= ScribbleLimits.MAX_PASS_MS

    override fun toString(): String =
        "passes=$passes length=%.1f shortest=%.2f gap=%.2f spread=%.1f straight=%.2f ms=%.0f"
            .format(medianPassMm, shortestPassRatio, gapRatio, spreadMm, straightness, passMs)
}

/**
 * Whether a finished stroke is a tight zigzag, in any direction. It only looks at the points on the
 * page, in millimeters: the zoom changes nothing. Takes one walk or two along the points.
 */
fun isScribble(points: StrokePoints): Boolean = measureScribble(points)?.isScribble == true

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
    val gaps = middles.zipWithNext { a, b -> abs(b - a) }.sorted()
    return ScribbleMeasures(
        passes = passes,
        medianPassMm = median,
        shortestPassRatio = lengths.min() / median,
        gapRatio = gaps[(ScribbleLimits.GAP_RANK * gaps.lastIndex).toInt()] / median,
        spreadMm = middles.max() - middles.min(),
        straightness = lengths.sum() / path.lengthMm,
        passMs = (path.t(turns[last + 1]) - path.t(turns[first])) / passes.toDouble(),
    )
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
        val cos = cos(angle)
        val sin = sin(angle)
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
