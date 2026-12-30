package com.anvret.androidnotes.ink

import android.view.MotionEvent

/**
 * Tells the [tools] which buttons of the stylus are held, from its events. Takes plain values,
 * those of a [MotionEvent], to test it. Allocates nothing. Main thread only.
 *
 * Every event tells which buttons are held, so a press or a release that was missed is found at the
 * next one. A hover event can be wrong though: when the layout changes, Compose sends the last one
 * it saw again, with the buttons of that time, although a button was pressed since. So for a stylus
 * that sends button events, those and the touches are believed, and a hover event only when the
 * stylus comes back.
 */
class StylusButtonReader(private val tools: ToolSwitch) {
    private var buttons = 0
    private var hasButtonEvents = false
    private var isAway = true

    /** The stylus was lifted. Without another event soon, it is too far: see [leave]. */
    var mayBeAway = false
        private set

    /**
     * To call for each pointer of an event, until one is a stylus.
     *
     * @param isLifted whether the event says that this pointer is lifted
     * @return whether the pointer is a stylus: the others say nothing about its buttons
     */
    fun read(action: Int, buttonState: Int, toolType: Int, isLifted: Boolean): Boolean {
        if (!StylusButtons.isStylus(toolType)) return false
        when (action) {
            // Compose makes some, which know nothing of the buttons.
            MotionEvent.ACTION_CANCEL -> return true
            MotionEvent.ACTION_HOVER_EXIT -> {
                leave()
                return true
            }
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE -> if (!hasButtonEvents || isAway) buttons = buttonState
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                hasButtonEvents = true
                buttons = buttonState
            }
            else -> buttons = buttonState
        }
        isAway = false
        mayBeAway = isLifted
        tools.updateButtons(
            eraser = StylusButtons.holdsEraser(buttons, toolType),
            lasso = StylusButtons.holdsLasso(buttons),
        )
        return true
    }

    /** The stylus is too far to be followed, or the notebook is not on screen. */
    fun leave() {
        isAway = true
        mayBeAway = false
        tools.leave()
    }
}
