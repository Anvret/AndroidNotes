package com.anvret.androidnotes.ink

import kotlin.math.abs
import kotlin.math.hypot

/** What the stylus grabs to change the selected strokes. A corner resizes them. */
enum class SelectionHandle(val isRight: Boolean = false, val isBottom: Boolean = false) {
    TOP_LEFT,
    TOP_RIGHT(isRight = true),
    BOTTOM_LEFT(isBottom = true),
    BOTTOM_RIGHT(isRight = true, isBottom = true),
    TURN,
}

/** The sizes of a [SelectionFrame], in pixels. */
class SelectionFrameSizes(
    /** Between the ink and the frame. */
    val padding: Float,
    /** The smallest side of the frame: the stylus must also grab a small selection. */
    val minSide: Float,
    val handleRadius: Float,
    /** How near a handle the stylus grabs it. */
    val handleReach: Float,
    /** From the frame to the handle that turns it. */
    val turnDistance: Float,
)

/**
 * The frame around the selected strokes and images, and its handles, in view pixels: what is drawn,
 * and where the stylus grabs them. Cut at the edges of the page, like them. While they are turned,
 * it turns with them; then it is straight again. [update] never allocates. Main thread only.
 *
 * @param isCovered what floats over the pages, that the handles avoid
 */
class SelectionFrame(
    private val session: EditorSession,
    private val sizes: SelectionFrameSizes,
    private val isCovered: CoveredArea,
) {
    // Without [degrees].
    var left = 0f
        private set

    var top = 0f
        private set

    var right = 0f
        private set

    var bottom = 0f
        private set

    /** How much it is turned, around ([pivotX], [pivotY]). */
    var degrees = 0f
        private set

    var pivotX = 0f
        private set

    var pivotY = 0f
        private set

    /** The handle that turns. */
    var turnX = 0f
        private set

    var turnY = 0f
        private set

    // The corners to grab, by handle.
    private val cornersX = FloatArray(4)
    private val cornersY = FloatArray(4)

    /** Whether a part of it can be seen. Without one, it has no handles. */
    var hasHandles = false
        private set

    val handleRadius: Float
        get() = sizes.handleRadius

    /** Follows the selection, its change and the viewport. False if its page is not on screen. */
    fun update(): Boolean {
        val selected = session.selection.selected ?: return false
        val index = session.visiblePageIndex(selected.pageId)
        if (index == PageLayout.NO_PAGE) return false
        val scale = session.viewport.pixelsPerMm.toFloat()
        val page = session.pages[index].size
        val change = selected.change
        val pageLeft = session.viewport.pageLeftPx(index)
        val pageTop = session.viewport.pageTopPx(index)
        val centerX = change.mapX(selected.turn.centerX, selected.turn.centerY)
        val centerY = change.mapY(selected.turn.centerX, selected.turn.centerY)
        degrees = selected.turnedBy.toFloat()
        pivotX = pageLeft + mm(centerX) * scale
        pivotY = pageTop + mm(centerY) * scale
        if (selected.keepsWidths) {
            val ink = selected.fixedWidths
            left = pageLeft + mm(ink.left).coerceIn(0f, page.widthMm) * scale
            top = pageTop + mm(ink.top).coerceIn(0f, page.heightMm) * scale
            right = pageLeft + mm(ink.right).coerceIn(0f, page.widthMm) * scale
            bottom = pageTop + mm(ink.bottom).coerceIn(0f, page.heightMm) * scale
        } else if (degrees == 0f) {
            val box = selected.bounds
            val size = change.a.toFloat()
            val x = mm(change.x)
            val y = mm(change.y)
            left = pageLeft + (box.left * size + x).coerceIn(0f, page.widthMm) * scale
            top = pageTop + (box.top * size + y).coerceIn(0f, page.heightMm) * scale
            right = pageLeft + (box.right * size + x).coerceIn(0f, page.widthMm) * scale
            bottom = pageTop + (box.bottom * size + y).coerceIn(0f, page.heightMm) * scale
        } else {
            // As it was, only moved: the canvas turns it.
            val box = selected.visibleBounds
            val x = mm(centerX - selected.turn.centerX)
            val y = mm(centerY - selected.turn.centerY)
            left = pageLeft + (box.left + x) * scale
            top = pageTop + (box.top + y) * scale
            right = pageLeft + (box.right + x) * scale
            bottom = pageTop + (box.bottom + y) * scale
        }
        val paddingX = maxOf(sizes.padding, (sizes.minSide - (right - left)) / 2)
        val paddingY = maxOf(sizes.padding, (sizes.minSide - (bottom - top)) / 2)
        left -= paddingX
        top -= paddingY
        right += paddingX
        bottom += paddingY
        placeHandles()
        return true
    }

    private fun mm(micrometers: Double) = (micrometers / MICROMETERS_PER_MM).toFloat()

    private fun placeHandles() {
        val width = session.viewport.widthPx.toFloat()
        val height = session.viewport.heightPx.toFloat()
        hasHandles = right > 0 && left < width && bottom > 0 && top < height
        if (!hasHandles) return
        turnX = onScreen((maxOf(left, 0f) + minOf(right, width)) / 2, width)
        val above = top - sizes.turnDistance
        val below = bottom + sizes.turnDistance
        // Inside, when the frame is as high as the screen.
        val insideTop = maxOf(top, 0f) + sizes.turnDistance
        val insideBottom = minOf(bottom, height) - sizes.turnDistance
        turnY =
            when {
                isFree(above, height) -> above
                isFree(below, height) -> below
                isFree(insideTop, height) -> insideTop
                isFree(insideBottom, height) -> insideBottom
                else -> {
                    // Nowhere is free: as far as it can be from the center.
                    val first = onScreen(above, height)
                    val last = onScreen(below, height)
                    if (abs(first - pivotY) >= abs(last - pivotY)) first else last
                }
            }
        for (index in cornersX.indices) placeCorner(index, width, height)
    }

    /** Not too near the center either: a small gesture would turn the strokes a lot. */
    private fun isFree(y: Float, height: Float) =
        y >= sizes.handleRadius &&
            y <= height - sizes.handleRadius &&
            hypot(turnX - pivotX, y - pivotY) >= sizes.turnDistance &&
            isClear(turnX, y)

    /** Whether nothing floats over a handle there. */
    private fun isClear(x: Float, y: Float): Boolean {
        val radius = sizes.handleRadius
        return !isCovered.covers(x, y) &&
            !isCovered.covers(x - radius, y) &&
            !isCovered.covers(x + radius, y) &&
            !isCovered.covers(x, y - radius) &&
            !isCovered.covers(x, y + radius)
    }

    /**
     * On the corner, or as near as possible on one of its sides if something floats over it, but
     * not past their middle. The stylus can grab it anywhere: only how far it goes counts.
     */
    private fun placeCorner(index: Int, width: Float, height: Float) {
        val handle = SelectionHandle.entries[index]
        val x = onScreen(if (handle.isRight) right else left, width)
        val y = onScreen(if (handle.isBottom) bottom else top, height)
        cornersX[index] = x
        cornersY[index] = y
        if (isClear(x, y)) return
        val otherX = onScreen(if (handle.isRight) left else right, width)
        val otherY = onScreen(if (handle.isBottom) top else bottom, height)
        val roomX = abs(otherX - x) / 2 - sizes.handleReach
        val roomY = abs(otherY - y) / 2 - sizes.handleReach
        val step = sizes.handleRadius
        var distance = step
        while (distance <= maxOf(roomX, roomY)) {
            val besideX = if (handle.isRight) x - distance else x + distance
            val besideY = if (handle.isBottom) y - distance else y + distance
            if (distance <= roomX && isClear(besideX, y)) {
                cornersX[index] = besideX
                return
            }
            if (distance <= roomY && isClear(x, besideY)) {
                cornersY[index] = besideY
                return
            }
            distance += step
        }
    }

    /** A handle stays on screen, even at the end of the frame that is not. */
    private fun onScreen(place: Float, length: Float) =
        maxOf(sizes.handleRadius, minOf(place, length - sizes.handleRadius))

    /** The middle of a handle. To call after [update], if it [hasHandles]. */
    fun handleX(handle: SelectionHandle): Float =
        if (handle == SelectionHandle.TURN) turnX else cornersX[handle.ordinal]

    fun handleY(handle: SelectionHandle): Float =
        if (handle == SelectionHandle.TURN) turnY else cornersY[handle.ordinal]

    /** The handle the stylus grabs there, or null. To call after [update]. */
    fun handleAt(xPx: Float, yPx: Float): SelectionHandle? {
        if (!hasHandles) return null
        var nearest: SelectionHandle? = null
        var nearestDistance = sizes.handleReach
        for (handle in SelectionHandle.entries) {
            val x = abs(xPx - handleX(handle))
            val y = abs(yPx - handleY(handle))
            // The corners leave the middle of a small frame, to move it.
            val isInMiddle =
                handle != SelectionHandle.TURN &&
                    contains(xPx, yPx) &&
                    (x > (right - left) / 4 || y > (bottom - top) / 4)
            val distance = hypot(x, y)
            if (isInMiddle || distance > nearestDistance) continue
            nearest = handle
            nearestDistance = distance
        }
        return nearest
    }

    /** Whether the stylus grabs the strokes there, if not a handle. To call after [update]. */
    fun contains(xPx: Float, yPx: Float): Boolean = xPx in left..right && yPx in top..bottom
}
