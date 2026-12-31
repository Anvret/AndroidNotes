package com.anvret.androidnotes.ink

import kotlin.math.abs

/** A stroke that starts this close to a long edge is a straight line along it. */
private const val SNAP_MM = 3.0

/** So does one that starts this far inside the edge: nobody lands exactly beside it. */
private const val SNAP_INSIDE_MM = 1.0

/**
 * Keeps the points of a stroke out of the [Ruler], and on its edge when they should be. The side of
 * the stroke touches the edge, not its middle, so that no ink goes under the ruler.
 * - A stroke that starts under the ruler draws nothing, even if it leaves it later.
 * - One that starts within [SNAP_MM] of a long edge, or [SNAP_INSIDE_MM] inside it, stays on the
 *   line of that edge, even past the ends of the ruler, until the pen goes more than [SNAP_MM] away
 *   from it. The other side of the line only counts past the ends: before, the ruler is there. If
 *   that line would start outside the page, nobody would see it: the stroke is free, or not drawn
 *   if there is no room.
 * - Any other one is free until it reaches the ruler. It then slides along that side, wherever the
 *   pen goes under or beyond it, until the pen passes the end of the side, or comes back more than
 *   [SNAP_MM] away from it. The short sides stop it too, but let go as soon as the pen comes back.
 *
 * It gives one point for each point, from the last one and the state, so the predicted points can
 * go through it too: [mark], then [rewind]. The ruler is read when the stroke starts. It works in
 * the axes of the ruler, in millimeters, from its center. Nothing here allocates.
 */
class RulerGuide {
    private enum class Mode {
        /** There is no ruler. */
        OFF,
        FREE,
        /** On the line of a long edge, until the pen leaves it. */
        SNAPPED,
        /** Along a long side, until the pen leaves it. */
        SLIDING,
        /** Along a short side. */
        SLIDING_END,
    }

    // The ruler and the pages when the stroke started. They stay the reference until its end.
    private var originXPx = 0.0
    private var originYPx = 0.0
    private var directionX = 1.0
    private var directionY = 0.0
    private var pixelsPerMm = 1.0

    /** Half the ruler, plus half the stroke: where the middle of the stroke cannot go. */
    private var limitAlong = 0.0
    private var limitAcross = 0.0

    // The state after the last point.
    private var mode = Mode.OFF

    /** The side it is on: -1 or 1. */
    private var side = 0
    private var along = 0.0
    private var across = 0.0

    /** Whether the ruler held a point of the stroke. The predicted points do not count. */
    var isGuided = false
        private set

    private var markedIsGuided = false
    private var markedMode = Mode.OFF
    private var markedSide = 0
    private var markedAlong = 0.0
    private var markedAcross = 0.0

    /** Where the last point goes, in view pixels. */
    var xPx = 0f
        private set

    var yPx = 0f
        private set

    /**
     * A stroke of [widthMm] starts. Returns false if it must not be drawn. Its first point then has
     * to go through [move] like the others.
     */
    fun start(
        ruler: Ruler,
        viewport: Viewport,
        widthMm: Double,
        startXPx: Float,
        startYPx: Float,
    ): Boolean {
        mode = Mode.OFF
        isGuided = false
        if (!ruler.isShown) return true
        originXPx = viewport.xPxOf(ruler.centerXMm).toDouble()
        originYPx = viewport.yPxOf(ruler.centerYMm).toDouble()
        directionX = ruler.directionX
        directionY = ruler.directionY
        pixelsPerMm = viewport.pixelsPerMm
        val halfLength = ruler.lengthMm / 2
        val halfWidth = Ruler.WIDTH_MM / 2
        limitAlong = halfLength + widthMm / 2
        limitAcross = halfWidth + widthMm / 2

        along = alongOf(startXPx, startYPx)
        across = acrossOf(startXPx, startYPx)
        val isBesideLongEdge = abs(along) <= halfLength
        if (isBesideLongEdge && abs(across) < halfWidth - SNAP_INSIDE_MM) return false
        mode =
            when {
                isBesideLongEdge && abs(across) <= maxOf(halfWidth + SNAP_MM, limitAcross) ->
                    Mode.SNAPPED
                // Beside a short side, where a wide stroke would go over the ruler.
                abs(along) < limitAlong && abs(across) < limitAcross -> Mode.SLIDING_END
                else -> Mode.FREE
            }
        side = if ((if (mode == Mode.SNAPPED) across else along) < 0) -1 else 1
        if (mode == Mode.FREE) return true

        val firstAlong = if (mode == Mode.SNAPPED) along else side * limitAlong
        val firstAcross = if (mode == Mode.SNAPPED) side * limitAcross else across
        val page = viewport.pageAt(startXPx, startYPx)
        if (viewport.pageAt(xOf(firstAlong, firstAcross), yOf(firstAlong, firstAcross)) == page) {
            return true
        }
        val hasRoom = abs(along) >= limitAlong || abs(across) >= limitAcross
        mode = if (hasRoom) Mode.FREE else Mode.OFF
        return hasRoom
    }

    /** Gives a point of the pen its place, in [xPx] and [yPx]. */
    fun move(penXPx: Float, penYPx: Float) {
        // The recorder drops a point that is not finite: it must not reach the state.
        if (mode == Mode.OFF || !penXPx.isFinite() || !penYPx.isFinite()) {
            xPx = penXPx
            yPx = penYPx
            return
        }
        val penAlong = alongOf(penXPx, penYPx)
        val penAcross = acrossOf(penXPx, penYPx)
        if (mode == Mode.FREE) hit(penAlong, penAcross)
        if (mode != Mode.FREE) isGuided = true
        when (mode) {
            Mode.SNAPPED -> follow(penAlong, penAcross)
            Mode.SLIDING -> slide(penAlong, penAcross)
            Mode.SLIDING_END -> slideAlongEnd(penAlong, penAcross)
            Mode.FREE,
            Mode.OFF -> put(penAlong, penAcross)
        }
        if (mode == Mode.FREE && along == penAlong && across == penAcross) {
            // Not touched, so not rounded either.
            xPx = penXPx
            yPx = penYPx
            return
        }
        xPx = xOf(along, across)
        yPx = yOf(along, across)
    }

    /** The points until [rewind] are only predicted. */
    fun mark() {
        markedIsGuided = isGuided
        markedMode = mode
        markedSide = side
        markedAlong = along
        markedAcross = across
    }

    fun rewind() {
        isGuided = markedIsGuided
        mode = markedMode
        side = markedSide
        along = markedAlong
        across = markedAcross
    }

    private fun follow(penAlong: Double, penAcross: Double) {
        val away = side * penAcross - limitAcross
        val isPastEnd = abs(penAlong) > limitAlong
        if (away <= SNAP_MM && (away >= -SNAP_MM || !isPastEnd)) {
            put(penAlong, side * limitAcross)
            return
        }
        mode = Mode.FREE
        val end = if (penAlong < 0) -1 else 1
        if (away > 0 || end * along >= limitAlong) {
            put(penAlong, penAcross)
        } else {
            // First to the corner: a line straight to the pen could cut through the ruler.
            put(end * limitAlong, side * limitAcross)
        }
    }

    private fun slide(penAlong: Double, penAcross: Double) {
        val away = side * penAcross - limitAcross
        val isPastEnd = abs(penAlong) > limitAlong
        if (away > SNAP_MM || (away >= 0 && isPastEnd)) {
            mode = Mode.FREE
            put(penAlong, penAcross)
        } else if (isPastEnd) {
            // First to the corner: a line straight to the pen could cut through the ruler.
            mode = Mode.FREE
            put(if (penAlong < 0) -limitAlong else limitAlong, side * limitAcross)
        } else {
            put(penAlong, side * limitAcross)
        }
    }

    private fun slideAlongEnd(penAlong: Double, penAcross: Double) {
        if (side * penAlong >= limitAlong) {
            mode = Mode.FREE
            put(penAlong, penAcross)
        } else if (abs(penAcross) > limitAcross) {
            mode = Mode.FREE
            put(side * limitAlong, if (penAcross < 0) -limitAcross else limitAcross)
        } else {
            put(side * limitAlong, penAcross)
        }
    }

    /**
     * Whether the line from the last point to the pen goes through the ruler, however far apart
     * they are. It then slides along the side where the line comes in.
     */
    private fun hit(penAlong: Double, penAcross: Double) {
        val stepAlong = penAlong - along
        val stepAcross = penAcross - across
        // When the line comes between the two long sides, then between the two short ones, and when
        // it goes out: 0 is the last point, 1 is the pen.
        val inAcross = entry(across, stepAcross, limitAcross)
        val inAlong = entry(along, stepAlong, limitAlong)
        val comesIn = maxOf(inAcross, inAlong, 0.0)
        val goesOut =
            minOf(
                exit(across, stepAcross, limitAcross),
                exit(along, stepAlong, limitAlong),
                1.0,
            )
        // Only touching the outline is not going through.
        if (comesIn >= goesOut) return
        val sideAcross = if (stepAcross < 0) 1 else -1
        val sideAlong = if (stepAlong < 0) 1 else -1
        val isThroughLongSide =
            if (inAcross == inAlong) {
                // At a corner: the side the pen is the least far behind.
                limitAcross - sideAcross * penAcross <= limitAlong - sideAlong * penAlong
            } else {
                inAcross > inAlong
            }
        mode = if (isThroughLongSide) Mode.SLIDING else Mode.SLIDING_END
        side = if (isThroughLongSide) sideAcross else sideAlong
    }

    private fun entry(from: Double, step: Double, limit: Double): Double =
        when {
            step > 0 -> (-limit - from) / step
            step < 0 -> (limit - from) / step
            abs(from) < limit -> Double.NEGATIVE_INFINITY
            else -> Double.POSITIVE_INFINITY
        }

    private fun exit(from: Double, step: Double, limit: Double): Double =
        when {
            step > 0 -> (limit - from) / step
            step < 0 -> (-limit - from) / step
            else -> Double.POSITIVE_INFINITY
        }

    private fun put(along: Double, across: Double) {
        this.along = along
        this.across = across
    }

    private fun xOf(along: Double, across: Double) =
        (originXPx + (along * directionX - across * directionY) * pixelsPerMm).toFloat()

    private fun yOf(along: Double, across: Double) =
        (originYPx + (along * directionY + across * directionX) * pixelsPerMm).toFloat()

    private fun alongOf(xPx: Float, yPx: Float) =
        ((xPx - originXPx) * directionX + (yPx - originYPx) * directionY) / pixelsPerMm

    private fun acrossOf(xPx: Float, yPx: Float) =
        ((yPx - originYPx) * directionX - (xPx - originXPx) * directionY) / pixelsPerMm
}
