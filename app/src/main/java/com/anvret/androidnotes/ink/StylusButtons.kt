package com.anvret.androidnotes.ink

import android.view.MotionEvent

/**
 * Which button of the stylus gives which tool. This is the only place that knows it: the main
 * button gives the eraser, the second one the lasso.
 *
 * Some styluses do not report a button for the eraser, but say that their tip became one
 * (`TOOL_TYPE_ERASER`): it is the same as holding the main button. The values are those of
 * [MotionEvent].
 */
object StylusButtons {
    fun isStylus(toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    fun holdsEraser(buttonState: Int, toolType: Int): Boolean =
        toolType == MotionEvent.TOOL_TYPE_ERASER ||
            buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0

    fun holdsLasso(buttonState: Int): Boolean =
        buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY != 0
}
