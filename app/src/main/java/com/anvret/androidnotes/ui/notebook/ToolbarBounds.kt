package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import com.anvret.androidnotes.model.ToolbarPosition
import kotlin.math.hypot

/** Dropped this close to its default place, the toolbar goes back there. */
private const val SNAP_CM = 1f

/**
 * The area the toolbar moves in, and its size, in pixels. The top left corner of the bar stays at
 * least [margin] away from the edges, whatever the position.
 */
data class ToolbarBounds(
    val areaWidth: Int,
    val areaHeight: Int,
    val barWidth: Int,
    val barHeight: Int,
    val margin: Int,
) {
    private val roomX = (areaWidth - barWidth - 2 * margin).coerceAtLeast(0)
    private val roomY = (areaHeight - barHeight - 2 * margin).coerceAtLeast(0)

    /** Whether only the size of the bar differs. */
    fun hasSameArea(other: ToolbarBounds): Boolean =
        areaWidth == other.areaWidth && areaHeight == other.areaHeight && margin == other.margin

    /** The top left corner of the bar at [position]. */
    fun offsetOf(position: ToolbarPosition) =
        Offset(margin + position.x * roomX, margin + position.y * roomY)

    /** The closest allowed place to [offset]. */
    fun clamp(offset: Offset) =
        Offset(
            offset.x.coerceIn(margin.toFloat(), (margin + roomX).toFloat()),
            offset.y.coerceIn(margin.toFloat(), (margin + roomY).toFloat()),
        )

    /** The position of a bar dropped at [offset], on a screen with this many pixels per cm. */
    fun positionOf(offset: Offset, pxPerCmX: Float, pxPerCmY: Float): ToolbarPosition {
        val place = clamp(offset)
        val default = offsetOf(ToolbarPosition.DEFAULT)
        val distanceCm = hypot((place.x - default.x) / pxPerCmX, (place.y - default.y) / pxPerCmY)
        if (distanceCm <= SNAP_CM) return ToolbarPosition.DEFAULT
        return ToolbarPosition(
            x = share(place.x, roomX, ToolbarPosition.DEFAULT.x),
            y = share(place.y, roomY, ToolbarPosition.DEFAULT.y),
        )
    }

    /** [default] when the bar cannot move in this direction. */
    private fun share(place: Float, room: Int, default: Float): Float =
        if (room == 0) default else ((place - margin) / room).coerceIn(ToolbarPosition.RANGE)
}
