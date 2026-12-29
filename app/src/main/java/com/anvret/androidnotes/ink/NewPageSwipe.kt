package com.anvret.androidnotes.ink

/**
 * The two swipes past the last page that create a new one. The first leaves [restPx] of background
 * open under the last page, with an invitation to go on. The second one, once lifted, creates the
 * page. Scrolling back, a second finger or a canceled touch closes the background again.
 *
 * Only the movements of a finger go through here: a fling or a zoom never opens the background.
 * Nothing here allocates.
 */
class NewPageSwipe(private val restPx: Float) {
    /** How far the pages are pulled past their end. */
    var overscrollPx = 0f
        private set

    /** True after a first swipe: the next one creates a page. */
    var isInviting = false
        private set

    /** Where [overscrollPx] has to go once no finger holds it. */
    val targetPx: Float
        get() = if (isInviting) restPx else 0f

    private var startPx = 0f

    /** True between two swipes too. */
    private var isCanceled = true

    /** A first finger touches the screen. */
    fun start() {
        startPx = overscrollPx
        isCanceled = false
    }

    /** Until the next [start], the finger only scrolls. */
    fun cancel() {
        isCanceled = true
        isInviting = false
    }

    /**
     * The finger may be the palm of a hand that writes: until the next [start] it cannot create a
     * page, nor open the background. An invitation already on screen stays.
     */
    fun ignoreTouch() {
        isCanceled = true
    }

    /**
     * The finger scrolls by [stepPx], positive towards the end of the notebook, with [roomPx] left
     * before it. Returns the part of the step that scrolls the pages.
     */
    fun drag(stepPx: Float, roomPx: Float): Float {
        // Even an ignored finger closes the background when it scrolls back.
        if (isCanceled && (!isInviting || stepPx >= 0f)) return stepPx
        if (stepPx < 0f) {
            val left = overscrollPx + stepPx
            if (left > 0f) {
                overscrollPx = left
                return 0f
            }
            overscrollPx = 0f
            startPx = 0f
            isInviting = false
            return left
        }
        val scrolled = stepPx.coerceAtMost(roomPx.coerceAtLeast(0f))
        // It can still be closing from further away.
        val limit = maxOf(overscrollPx, if (isInviting) 2 * restPx else restPx)
        overscrollPx = (overscrollPx + stepPx - scrolled).coerceAtMost(limit)
        return scrolled
    }

    /** The last finger is lifted. Returns true if this swipe creates a page. */
    fun release(): Boolean {
        val swiped = overscrollPx - startPx
        val creates = !isCanceled && isInviting && swiped >= restPx / 2
        isInviting =
            when {
                creates -> false
                isCanceled -> isInviting
                // A tap leaves the invitation, a swipe back removes it.
                isInviting -> swiped >= 0f
                else -> swiped > 0f && overscrollPx >= restPx / 2
            }
        isCanceled = true
        return creates
    }

    /** A step of the animation towards [targetPx]. */
    fun animateTo(px: Float) {
        overscrollPx = px
    }

    /** Closes the background at once. */
    fun reset() {
        cancel()
        overscrollPx = 0f
    }
}
