package com.anvret.androidnotes.ink

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SNAP_STEP_DEGREES = 45.0
private const val SNAP_WITHIN_DEGREES = 2.0

/** The part of the width of the screen that a new ruler takes. */
private const val FIRST_LENGTH_SHARE = 0.7
private const val MM_PER_CM = 10.0

/**
 * The straight edge that lies on the pages. It is placed like them, in the millimeters of
 * [PageLayout], so it scrolls and zooms with them, and can lie over two pages of different widths.
 * It belongs to the [EditorSession]: it is never saved. Nothing here allocates. Main thread only.
 */
class Ruler {
    var isShown = false
        private set

    /** The middle of the ruler. */
    var centerXMm = 0.0
        private set

    var centerYMm = 0.0
        private set

    /** 0 when it is not placed yet. */
    var lengthMm = 0.0
        private set

    /** Clockwise from the horizontal. Snapped: [turnTo] is given the free angle. */
    var angleDegrees = 0.0
        private set

    /** The direction of the edges, of length 1. */
    var directionX = 1.0
        private set

    var directionY = 0.0
        private set

    /** Where the center can be: a ruler outside it could never be reached again. */
    private var areaWidthMm = 0.0
    private var areaHeightMm = 0.0

    /** The angle between its edges and the horizontal: 0 to 90, in whole degrees. */
    val shownAngle: Int
        get() {
            val angle = angleDegrees.mod(180.0)
            return minOf(angle, 180.0 - angle).roundToInt()
        }

    /** Shown again where it was, or on screen if it is not there any more. */
    fun show(viewport: Viewport) {
        isShown = true
        if (lengthMm == 0.0) {
            val length = viewport.screenWidthMm * FIRST_LENGTH_SHARE
            lengthMm = clampLength(floor(length / MM_PER_CM) * MM_PER_CM)
        } else if (isOnScreen(viewport)) {
            return
        }
        moveTo(viewport.xMmAt(viewport.widthPx / 2f), viewport.yMmAt(viewport.heightPx / 2f))
    }

    fun hide() {
        isShown = false
    }

    /**
     * Follows a change of the pages. The ruler stays on the page it lies on, [oldIndex], now at
     * [newIndex]. If that page is gone ([PageLayout.NO_PAGE]), the ruler stays at the same height.
     */
    fun followPages(old: PageLayout, new: PageLayout, oldIndex: Int, newIndex: Int) {
        areaWidthMm = new.widthMm
        areaHeightMm = new.heightMm
        if (lengthMm == 0.0) return
        val movedMm =
            if (newIndex == PageLayout.NO_PAGE) 0.0 else new.topMm(newIndex) - old.topMm(oldIndex)
        moveTo(centerXMm, centerYMm + movedMm)
    }

    /** How far along the ruler a point is, from its center. */
    fun alongMm(xMm: Double, yMm: Double): Double =
        (xMm - centerXMm) * directionX + (yMm - centerYMm) * directionY

    /** How far across the ruler a point is, from its center. */
    fun acrossMm(xMm: Double, yMm: Double): Double =
        (yMm - centerYMm) * directionX - (xMm - centerXMm) * directionY

    fun contains(xMm: Double, yMm: Double): Boolean =
        abs(alongMm(xMm, yMm)) <= lengthMm / 2 && abs(acrossMm(xMm, yMm)) <= WIDTH_MM / 2

    fun moveTo(xMm: Double, yMm: Double) {
        centerXMm = xMm.coerceIn(-areaWidthMm / 2, areaWidthMm / 2)
        centerYMm = yMm.coerceIn(0.0, areaHeightMm)
    }

    /**
     * Like [moveTo], for a finger. A longer ruler can have its center outside the area: it then
     * stays there, or comes closer, instead of jumping back.
     */
    fun dragTo(xMm: Double, yMm: Double) {
        val halfWidthMm = areaWidthMm / 2
        centerXMm = xMm.coerceIn(minOf(-halfWidthMm, centerXMm), maxOf(halfWidthMm, centerXMm))
        centerYMm = yMm.coerceIn(minOf(0.0, centerYMm), maxOf(areaHeightMm, centerYMm))
    }

    /** Turns around the center. Close to a multiple of 45°, the ruler takes that angle. */
    fun turnTo(freeDegrees: Double) {
        val nearest = round(freeDegrees / SNAP_STEP_DEGREES) * SNAP_STEP_DEGREES
        val isNear = abs(freeDegrees - nearest) <= SNAP_WITHIN_DEGREES
        angleDegrees = if (isNear) nearest else freeDegrees
        val radians = Math.toRadians(angleDegrees)
        directionX = cos(radians)
        directionY = sin(radians)
    }

    /** Changes the length. The end on the other side of [side] (-1 or 1) stays in place. */
    fun resizeTo(newLengthMm: Double, side: Int) {
        val length = clampLength(newLengthMm)
        val shift = side * (length - lengthMm) / 2
        lengthMm = length
        // Not kept in the area, see dragTo: the other end would move.
        centerXMm += shift * directionX
        centerYMm += shift * directionY
    }

    /** Whether the part of its axis closest to the middle of the screen is on screen. */
    private fun isOnScreen(viewport: Viewport): Boolean {
        val xMm = viewport.xMmAt(viewport.widthPx / 2f)
        val yMm = viewport.yMmAt(viewport.heightPx / 2f)
        val along = alongMm(xMm, yMm).coerceIn(-lengthMm / 2, lengthMm / 2)
        val xPx = viewport.xPxOf(centerXMm + along * directionX)
        val yPx = viewport.yPxOf(centerYMm + along * directionY)
        return xPx >= 0f && xPx <= viewport.widthPx && yPx >= 0f && yPx <= viewport.heightPx
    }

    private fun clampLength(lengthMm: Double) = lengthMm.coerceIn(MIN_LENGTH_MM, MAX_LENGTH_MM)

    companion object {
        const val WIDTH_MM = 16.0
        const val MIN_LENGTH_MM = 30.0

        /** Longer than the diagonal of the largest page. */
        const val MAX_LENGTH_MM = 400.0
    }
}

/**
 * The fingers on the ruler: one moves it, or changes its length from an end, two turn it. Places
 * are in the millimeters of [PageLayout], so a finger keeps the point of the ruler it holds even if
 * others scroll the pages meanwhile. Nothing here allocates.
 */
class RulerGesture(private val ruler: Ruler) {
    private enum class Mode {
        NONE,
        MOVE,
        RESIZE,
        TURN,
    }

    private val ids = IntArray(2)
    private val xs = DoubleArray(2)
    private val ys = DoubleArray(2)
    private var count = 0
    private var mode = Mode.NONE

    /**
     * Until a finger has moved enough from where it was at the last landing: they may only rest.
     */
    private var isWaiting = false
    private val waitingXs = DoubleArray(2)
    private val waitingYs = DoubleArray(2)

    // What the fingers hold: a point of the ruler, from its center.
    private var heldAlong = 0.0
    private var heldAcross = 0.0

    /** The end being pulled: -1 or 1. */
    private var side = 0

    /** Kept free of any snapping, so that a slow turn still leaves a snapped angle. */
    private var freeDegrees = 0.0
    private var fingerDegrees = 0.0

    /** Lets go of the ruler. The fingers still down do nothing more to it. */
    fun release() {
        count = 0
        mode = Mode.NONE
    }

    /**
     * A finger lands. Returns whether it is on the ruler: it then belongs to it until it is lifted.
     *
     * @param handleMm the length of the handle at each end
     * @param canHold false if the finger may be the palm: it then does nothing to the ruler
     */
    fun land(
        id: Int,
        xMm: Double,
        yMm: Double,
        handleMm: Double,
        canHold: Boolean = true,
    ): Boolean {
        if (!ruler.isShown || !ruler.contains(xMm, yMm)) return false
        // A third finger does nothing.
        if (!canHold || count == 2) return true
        ids[count] = id
        xs[count] = xMm
        ys[count] = yMm
        count++
        val along = ruler.alongMm(xMm, yMm)
        val isOnHandle = abs(along) >= ruler.lengthMm / 2 - handleMm
        hold(if (count == 2) Mode.TURN else if (isOnHandle) Mode.RESIZE else Mode.MOVE)
        side = if (along < 0) -1 else 1
        xs.copyInto(waitingXs)
        ys.copyInto(waitingYs)
        isWaiting = true
        return true
    }

    /** A finger is lifted. Another one still there goes on moving the ruler. */
    fun lift(id: Int) {
        val index = indexOf(id)
        if (index < 0) return
        if (index == 0) {
            xs[0] = xs[1]
            ys[0] = ys[1]
            ids[0] = ids[1]
            waitingXs[0] = waitingXs[1]
            waitingYs[0] = waitingYs[1]
        }
        count--
        val wasWaiting = isWaiting
        hold(if (count == 0) Mode.NONE else Mode.MOVE)
        isWaiting = wasWaiting
    }

    /** The new place of a finger. Its effect comes with [apply]. */
    fun move(id: Int, xMm: Double, yMm: Double) {
        val index = indexOf(id)
        if (index < 0) return
        xs[index] = xMm
        ys[index] = yMm
    }

    /** To call once all the fingers have their new place. Returns whether the ruler changed. */
    fun apply(slopMm: Double): Boolean {
        if (mode == Mode.NONE) return false
        if (isWaiting) {
            if (!hasMovedBeyond(slopMm)) return false
            // Starts from here, so that the ruler does not jump.
            isWaiting = false
            hold(mode)
            return false
        }
        when (mode) {
            Mode.NONE -> Unit
            Mode.MOVE -> putHeldPointAt(xs[0], ys[0])
            Mode.RESIZE -> {
                val pulled = ruler.alongMm(xs[0], ys[0]) - heldAlong
                // The center moves with the end, by half: the held point must follow it.
                val before = ruler.lengthMm
                ruler.resizeTo(before + side * pulled, side)
                heldAlong += side * (ruler.lengthMm - before) / 2
            }
            Mode.TURN -> {
                val degrees = degreesBetweenFingers()
                freeDegrees += (degrees - fingerDegrees + 540.0).mod(360.0) - 180.0
                fingerDegrees = degrees
                ruler.turnTo(freeDegrees)
                putHeldPointAt((xs[0] + xs[1]) / 2, (ys[0] + ys[1]) / 2)
            }
        }
        return true
    }

    private fun hasMovedBeyond(slopMm: Double): Boolean {
        for (index in 0 until count) {
            val moved = hypot(xs[index] - waitingXs[index], ys[index] - waitingYs[index])
            if (moved > slopMm) return true
        }
        return false
    }

    private fun indexOf(id: Int): Int {
        for (index in 0 until count) if (ids[index] == id) return index
        return -1
    }

    /** Starts [newMode] from where the fingers and the ruler are now. */
    private fun hold(newMode: Mode) {
        mode = newMode
        isWaiting = false
        if (count == 0) return
        val last = count - 1
        val x = (xs[0] + xs[last]) / 2
        val y = (ys[0] + ys[last]) / 2
        heldAlong = ruler.alongMm(x, y)
        heldAcross = ruler.acrossMm(x, y)
        if (newMode == Mode.TURN) {
            freeDegrees = ruler.angleDegrees
            fingerDegrees = degreesBetweenFingers()
        }
    }

    private fun putHeldPointAt(xMm: Double, yMm: Double) =
        ruler.dragTo(
            xMm - heldAlong * ruler.directionX + heldAcross * ruler.directionY,
            yMm - heldAlong * ruler.directionY - heldAcross * ruler.directionX,
        )

    private fun degreesBetweenFingers() = Math.toDegrees(atan2(ys[1] - ys[0], xs[1] - xs[0]))
}
