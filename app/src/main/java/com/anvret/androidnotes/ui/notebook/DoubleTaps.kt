package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset

/**
 * Tells the second tap of a double tap, without making the first one wait: a button acts at once,
 * then says with [onTap] what a second tap would do.
 *
 * The second tap is found by its place on screen, not by the button under it, because the first one
 * may have moved the buttons: the toolbar changes size with the tool.
 */
class DoubleTaps(private val timeoutMillis: Long, private val slop: Float) {
    private var lastDown = Offset.Zero
    private var lastTapMillis = 0L
    private var secondTap: (() -> Unit)? = null

    /** A pointer landed. Returns what to do if it is a second tap, else null. */
    fun onDown(place: Offset, timeMillis: Long): (() -> Unit)? {
        val action = secondTap.takeIf {
            timeMillis - lastTapMillis <= timeoutMillis && (place - lastDown).getDistance() <= slop
        }
        lastDown = place
        secondTap = null
        return action
    }

    /** The pointer of the last [onDown] tapped a button. */
    fun onTap(timeMillis: Long, secondTap: () -> Unit) {
        lastTapMillis = timeMillis
        this.secondTap = secondTap
    }
}
