package com.anvret.androidnotes.ui.notebook

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import com.anvret.androidnotes.model.ToolbarPosition

/**
 * Where the toolbar is on screen, during a drag included. Only [place] reads what changes, in the
 * placement phase, so moving the bar recomposes nothing. Main thread only.
 */
@Stable
class ToolbarPlacement {
    /** Where the finger wants the bar, maybe out of bounds. Null when it is not dragged. */
    private var dragged by mutableStateOf<Offset?>(null)

    /** Where the last drag left it. It wins over the saved position, which arrives later. */
    private var dropped by mutableStateOf<ToolbarPosition?>(null)

    // The last placement. Null while there is no bar on screen.
    private var bounds: ToolbarBounds? = null
    private var offset = Offset.Zero

    /**
     * Where the bar was when its size changed. It keeps its left edge there as far as it fits, so
     * that the tools stay under the finger when the favorites come and go. A bar that had to move
     * to fit does not go back when it shrinks: the second tap of a double tap would miss it.
     */
    private var anchor: Offset? = null

    /** Returns the top left corner of the bar. Called again when it moves. */
    fun place(bounds: ToolbarBounds, saved: ToolbarPosition): IntOffset {
        val previous = this.bounds
        if (previous != null && previous != bounds) {
            anchor = if (previous.hasSameArea(bounds)) offset else null
        }
        this.bounds = bounds
        offset = (dragged ?: anchor)?.let(bounds::clamp) ?: bounds.offsetOf(dropped ?: saved)
        return offset.round()
    }

    fun startDrag() {
        dragged = offset
    }

    fun dragBy(change: Offset) {
        dragged = dragged?.plus(change)
    }

    /** Ends the drag and returns the position to save, or null if there was none. */
    fun drop(pxPerCmX: Float, pxPerCmY: Float): ToolbarPosition? {
        val place = dragged ?: return null
        val position = bounds?.positionOf(place, pxPerCmX, pxPerCmY)
        dragged = null
        anchor = null
        if (position != null) dropped = position
        return position
    }

    /** From a point of the bar to the same point of the area it moves in. */
    fun toArea(pointInBar: Offset): Offset = offset + pointInBar

    /** The bar on screen, or null if there is none. */
    fun barBounds(): Rect? = bounds?.let {
        Rect(offset, Size(it.barWidth.toFloat(), it.barHeight.toFloat()))
    }

    /** Whether the bar is over this point. */
    fun covers(x: Float, y: Float): Boolean {
        val bounds = bounds ?: return false
        return x >= offset.x &&
            x < offset.x + bounds.barWidth &&
            y >= offset.y &&
            y < offset.y + bounds.barHeight
    }

    /** The bar left the screen. */
    fun remove() {
        bounds = null
        dragged = null
        anchor = null
    }
}
