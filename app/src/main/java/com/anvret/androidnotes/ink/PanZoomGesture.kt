package com.anvret.androidnotes.ink

import kotlin.math.abs
import kotlin.math.hypot

/** The fingers of a pinch rarely leave the screen together: the last one lifts within this time. */
private const val PINCH_END_MS = 100L

/**
 * Turns the fingers on the screen into scroll and zoom steps. The fingers are summed up by their
 * center and their span, the mean distance to that center. Nothing here allocates.
 */
class PanZoomGesture(private val touchSlopPx: Float) {
    /** False until the fingers have moved enough: it may still be a tap or a long press. */
    var isMoving = false
        private set

    /** The last step: how far the center moved, and by how much the span was multiplied. */
    var stepX = 0f
        private set

    var stepY = 0f
        private set

    var stepZoom = 1f
        private set

    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var liftedAtMs = 0L

    /** A first finger touches the screen. */
    fun start(centerX: Float, centerY: Float) {
        isMoving = false
        liftedAtMs = 0L
        changeFingers(centerX, centerY, span = 0f)
    }

    /** A finger was lifted at [timeMs], others are still on the screen. */
    fun liftFinger(centerX: Float, centerY: Float, span: Float, timeMs: Long) {
        liftedAtMs = timeMs
        changeFingers(centerX, centerY, span)
    }

    /** True if the last finger, lifted at [timeMs], ends a scroll and not a pinch. */
    fun canFling(timeMs: Long): Boolean = isMoving && timeMs - liftedAtMs > PINCH_END_MS

    /** A finger was added or removed: the center jumps, but the pages must not. */
    fun changeFingers(centerX: Float, centerY: Float, span: Float) {
        lastX = centerX
        lastY = centerY
        lastSpan = span
    }

    /** Returns true if there is a new step to apply. */
    fun move(centerX: Float, centerY: Float, span: Float): Boolean {
        if (!isMoving) {
            val distance = hypot(centerX - lastX, centerY - lastY)
            if (distance <= touchSlopPx && abs(span - lastSpan) <= touchSlopPx) return false
            // Starts from here, so that the pages do not jump by the slop.
            isMoving = true
            changeFingers(centerX, centerY, span)
            return false
        }
        stepX = centerX - lastX
        stepY = centerY - lastY
        // The span of a single finger is 0.
        stepZoom = if (span > 0f && lastSpan > 0f) span / lastSpan else 1f
        changeFingers(centerX, centerY, span)
        return true
    }
}
