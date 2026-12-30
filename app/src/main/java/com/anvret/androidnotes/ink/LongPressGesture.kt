package com.anvret.androidnotes.ink

import kotlin.math.hypot

/**
 * Tells a long press of a single finger from a tap, a scroll or a pinch. The view measures the time
 * and calls [timeout]. Nothing here allocates.
 */
class LongPressGesture(private val touchSlopPx: Float) {
    private enum class State {
        IDLE,
        PENDING,
        DONE,
    }

    private var state = State.IDLE

    /** Where the finger landed. */
    var x = 0f
        private set

    var y = 0f
        private set

    /** The finger is down and may still make a long press. */
    val isPending: Boolean
        get() = state == State.PENDING

    /** It was a long press: the fingers must do nothing else until they are all lifted. */
    val isDone: Boolean
        get() = state == State.DONE

    /** A first pointer lands. [canPress] is false for the stylus or outside the canvas. */
    fun start(x: Float, y: Float, canPress: Boolean) {
        this.x = x
        this.y = y
        state = if (canPress) State.PENDING else State.IDLE
    }

    fun move(x: Float, y: Float) {
        if (isPending && hypot(x - this.x, y - this.y) > touchSlopPx) cancel()
    }

    /** Another pointer landed, the finger was lifted, or the system took the gesture. */
    fun cancel() {
        if (isPending) state = State.IDLE
    }

    /**
     * The finger was held long enough. Returns true if this is a long press on a page. Elsewhere
     * nothing happens, and the finger can still scroll.
     */
    fun timeout(isOnPage: Boolean): Boolean {
        if (!isPending) return false
        state = if (isOnPage) State.DONE else State.IDLE
        return isOnPage
    }
}
