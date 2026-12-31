package com.anvret.androidnotes.ui.notebook

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import com.anvret.androidnotes.ink.SelectionFrame

/**
 * Where the bar of the selection is on screen: near the selected strokes, wherever they are and
 * whatever the zoom. Like [ToolbarPlacement], only [place] reads what changes, so following a
 * scroll recomposes nothing. Main thread only.
 */
@Stable
class SelectionBarPlacement(private val toolbar: ToolbarPlacement) {
    /** Around the selected strokes, in the area. Null if they are not on screen, or moving. */
    private var frame by mutableStateOf<Rect?>(null)

    /** The bar at its last place, or null if it was not on screen. */
    private var bounds: Rect? = null

    /** Takes the place of the selection. Cheap if it did not change. */
    fun follow(frame: SelectionFrame?) {
        val last = this.frame
        if (frame == null) {
            if (last != null) this.frame = null
            return
        }
        val isSame =
            last != null &&
                last.left == frame.left &&
                last.top == frame.top &&
                last.right == frame.right &&
                last.bottom == frame.bottom
        if (!isSame) this.frame = Rect(frame.left, frame.top, frame.right, frame.bottom)
    }

    /** Returns the top left corner of the bar, or null to hide it. */
    fun place(area: IntSize, bar: IntSize, margin: Int): IntOffset? {
        val offset = frame?.let {
            selectionBarOffset(it, area, bar, margin, toolbar.barBounds())?.round()
        }
        bounds = offset?.let { Rect(it.toOffset(), bar.toSize()) }
        return offset
    }

    /** Whether the bar is over this point. */
    fun covers(x: Float, y: Float): Boolean = bounds?.contains(Offset(x, y)) == true

    /** The bar left the screen. */
    fun remove() {
        bounds = null
    }
}

/**
 * The place of a [bar] for the strokes in [frame]: above them, or below them, or over them at the
 * top or at the bottom of what is on screen. The first one that is entirely in the [area] and not
 * under the [toolbar]. Null if the strokes are not on screen.
 */
internal fun selectionBarOffset(
    frame: Rect,
    area: IntSize,
    bar: IntSize,
    margin: Int,
    toolbar: Rect?,
): Offset? {
    val visible = frame.intersect(Rect(Offset.Zero, area.toSize()))
    if (visible.width <= 0 || visible.height <= 0) return null
    val maxX = (area.width - margin - bar.width).coerceAtLeast(margin).toFloat()
    val maxY = (area.height - margin - bar.height).coerceAtLeast(margin).toFloat()
    val x = (visible.center.x - bar.width / 2f).coerceIn(margin.toFloat(), maxX)
    val top = (visible.top + margin).coerceIn(margin.toFloat(), maxY)
    val bottom = (visible.bottom - margin - bar.height).coerceIn(margin.toFloat(), maxY)
    val places = floatArrayOf(frame.top - margin - bar.height, frame.bottom + margin, top, bottom)
    for (y in places) {
        val place = Rect(Offset(x, y), bar.toSize())
        val fits = y >= margin && y <= maxY
        if (fits && toolbar?.overlaps(place) != true) return place.topLeft
    }
    // The toolbar covers the whole selection: right below it, or above it if there is no room.
    val belowToolbar = checkNotNull(toolbar).bottom + margin
    val y = if (belowToolbar <= maxY) belowToolbar else toolbar.top - margin - bar.height
    return Offset(x, y.coerceIn(margin.toFloat(), maxY))
}
