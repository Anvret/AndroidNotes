package com.anvret.androidnotes.model

/**
 * Where the toolbar is, as a share of the room it has to move: 0 is against the left or top edge, 1
 * against the right or bottom one. So it stays on screen in a window of any size.
 */
data class ToolbarPosition(val x: Float, val y: Float) {
    init {
        require(x in RANGE && y in RANGE) { "Outside the window: $x, $y" }
    }

    companion object {
        val RANGE = 0f..1f

        /** Top center. */
        val DEFAULT = ToolbarPosition(0.5f, 0f)
    }
}
