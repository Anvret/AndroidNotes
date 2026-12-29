package com.anvret.androidnotes.ink

import kotlin.math.hypot

/** Android keeps pointer IDs between 0 and 31. */
private const val POINTER_ID_COUNT = 32

/**
 * Finds the double taps of two or three fingers. All the fingers of a tap must be down together,
 * stay in place, and be lifted within [timeoutMs]. The second tap needs as many fingers as the
 * first one and must start within [timeoutMs] of its end.
 *
 * A touch is everything from the first pointer down to the last one up. Nothing here allocates.
 */
class FingerDoubleTaps(private val touchSlopPx: Float, private val timeoutMs: Long) {
    /** Where each finger landed, by pointer ID. */
    private val downX = FloatArray(POINTER_ID_COUNT)
    private val downY = FloatArray(POINTER_ID_COUNT)

    private var startedAtMs = 0L
    private var fingerCount = 0
    private var isLifting = false

    /** Whether the current touch may still be a tap. */
    private var canBeTap = false

    /** How many fingers made the last touch, or 0 if a second tap cannot follow it. */
    private var firstTapFingers = 0
    private var firstTapEndMs = 0L

    /** A new touch starts. Call [land] or [cancel] for its first pointer too. */
    fun start(timeMs: Long) {
        if (timeMs - firstTapEndMs > timeoutMs) firstTapFingers = 0
        startedAtMs = timeMs
        fingerCount = 0
        isLifting = false
        canBeTap = true
    }

    fun land(pointerId: Int, x: Float, y: Float) {
        // One finger rests while another one taps.
        if (isLifting) cancel()
        downX[pointerId] = x
        downY[pointerId] = y
        fingerCount++
    }

    fun move(pointerId: Int, x: Float, y: Float) {
        if (canBeTap && hypot(x - downX[pointerId], y - downY[pointerId]) > touchSlopPx) cancel()
    }

    /** A finger is lifted, others are still down. */
    fun lift() {
        isLifting = true
    }

    /** This touch is something else: the stylus, a scroll, a finger on the toolbar... */
    fun cancel() {
        canBeTap = false
        firstTapFingers = 0
    }

    /** The last finger is lifted. Returns how many fingers made a double tap, or 0. */
    fun release(timeMs: Long): Int {
        val isTap = canBeTap && fingerCount in 2..3 && timeMs - startedAtMs <= timeoutMs
        val isSecondTap = isTap && fingerCount == firstTapFingers
        canBeTap = false
        firstTapFingers = if (isTap && !isSecondTap) fingerCount else 0
        firstTapEndMs = timeMs
        return if (isSecondTap) fingerCount else 0
    }
}
