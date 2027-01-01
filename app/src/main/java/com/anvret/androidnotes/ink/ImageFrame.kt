package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The frame around the selected image and its handles, in view pixels: what is drawn, and where a
 * finger grabs them. It is turned like the image, and not cut at the edges of the page: an image
 * that goes past them must be brought back. [update] never allocates. Main thread only.
 *
 * @param isCovered what floats over the pages, that the handle that turns avoids
 */
class ImageFrame(
    private val session: EditorSession,
    private val sizes: SelectionFrameSizes,
    private val isCovered: CoveredArea,
) {
    /** The middle of the image, around which the frame is turned by [degrees]. */
    var centerX = 0f
        private set

    var centerY = 0f
        private set

    var degrees = 0f
        private set

    // From the center to the sides, before the rotation.
    var halfWidth = 0f
        private set

    var halfHeight = 0f
        private set

    /** Where the line of the handle that turns leaves the frame. */
    var turnEdgeX = 0f
        private set

    var turnEdgeY = 0f
        private set

    /** Whether a part of it can be seen. Without one, it has no handles. */
    var hasHandles = false
        private set

    // By handle.
    private val handlesX = FloatArray(SelectionHandle.entries.size)
    private val handlesY = FloatArray(SelectionHandle.entries.size)
    private var radians = 0.0

    val handleRadius: Float
        get() = sizes.handleRadius

    /** Follows the image, its change and the viewport. False if its page is not on screen. */
    fun update(): Boolean {
        val selected = session.images.selected ?: return false
        val index = session.visiblePageIndex(selected.page.id)
        if (index == PageLayout.NO_PAGE) return false
        val image: PageImage = selected.shown
        val scale = session.viewport.pixelsPerMm / MICROMETERS_PER_MM
        centerX = session.viewport.pageLeftPx(index) + (image.visibleCenterX * scale).toFloat()
        centerY = session.viewport.pageTopPx(index) + (image.visibleCenterY * scale).toFloat()
        radians = image.rotation.toDouble()
        degrees = (radians * 180 / PI).toFloat()
        val minHalf = sizes.minSide / 2
        halfWidth = maxOf((image.visibleWidth * scale / 2).toFloat() + sizes.padding, minHalf)
        halfHeight = maxOf((image.visibleHeight * scale / 2).toFloat() + sizes.padding, minHalf)
        placeHandles()
        return true
    }

    private fun placeHandles() {
        val width = session.viewport.widthPx.toFloat()
        val height = session.viewport.heightPx.toFloat()
        // Around the turned frame.
        val reachX = maxOf(abs(x(halfWidth, halfHeight)), abs(x(halfWidth, -halfHeight)))
        val reachY = maxOf(abs(y(halfWidth, halfHeight)), abs(y(halfWidth, -halfHeight)))
        hasHandles =
            centerX + reachX > 0 &&
                centerX - reachX < width &&
                centerY + reachY > 0 &&
                centerY - reachY < height
        if (!hasHandles) return
        for (index in handlesX.indices) {
            val handle = HANDLES[index]
            if (handle == SelectionHandle.TURN) continue
            val cornerX = if (handle.isRight) halfWidth else -halfWidth
            val cornerY = if (handle.isBottom) halfHeight else -halfHeight
            // On screen, even if the corner is not: a large image must be made smaller.
            handlesX[index] = onScreen(centerX + x(cornerX, cornerY), width)
            handlesY[index] = onScreen(centerY + y(cornerX, cornerY), height)
        }
        placeTurnHandle(width, height)
    }

    /** Outside the frame, in the middle of the first side where it can be seen and grabbed. */
    private fun placeTurnHandle(width: Float, height: Float) {
        val turn = SelectionHandle.TURN.ordinal
        for (side in 0 until SIDES) {
            val directionX = if (side == LEFT) -1 else if (side == RIGHT) 1 else 0
            val directionY = if (side == TOP) -1 else if (side == BOTTOM) 1 else 0
            val edgeX = directionX * halfWidth
            val edgeY = directionY * halfHeight
            val outX = edgeX + directionX * sizes.turnDistance
            val outY = edgeY + directionY * sizes.turnDistance
            handlesX[turn] = centerX + x(outX, outY)
            handlesY[turn] = centerY + y(outX, outY)
            turnEdgeX = centerX + x(edgeX, edgeY)
            turnEdgeY = centerY + y(edgeX, edgeY)
            if (isFree(handlesX[turn], handlesY[turn], width, height)) return
        }
        // The image is larger than the screen: at the middle of the first free end of it.
        turnEdgeX = width / 2
        turnEdgeY = sizes.turnDistance * 2
        if (!isFree(turnEdgeX, turnEdgeY, width, height)) {
            turnEdgeY = height - sizes.turnDistance * 2
        }
        handlesX[turn] = turnEdgeX
        handlesY[turn] = turnEdgeY
    }

    private fun isFree(x: Float, y: Float, width: Float, height: Float): Boolean {
        val radius = sizes.handleRadius
        return x in radius..width - radius &&
            y in radius..height - radius &&
            !isCovered.covers(x, y) &&
            !isCovered.covers(x - radius, y) &&
            !isCovered.covers(x + radius, y) &&
            !isCovered.covers(x, y - radius) &&
            !isCovered.covers(x, y + radius)
    }

    private fun onScreen(place: Float, length: Float) =
        maxOf(sizes.handleRadius, minOf(place, length - sizes.handleRadius))

    private fun x(x: Float, y: Float) = turnedX(radians, x.toDouble(), y.toDouble()).toFloat()

    private fun y(x: Float, y: Float) = turnedY(radians, x.toDouble(), y.toDouble()).toFloat()

    /** The middle of a handle. To call after [update], if it [hasHandles]. */
    fun handleX(handle: SelectionHandle): Float = handlesX[handle.ordinal]

    fun handleY(handle: SelectionHandle): Float = handlesY[handle.ordinal]

    /** The handle a finger grabs there, or null. To call after [update]. */
    fun handleAt(xPx: Float, yPx: Float): SelectionHandle? {
        if (!hasHandles) return null
        var nearest: SelectionHandle? = null
        var nearestDistance = sizes.handleReach
        for (handle in HANDLES) {
            val x = xPx - handleX(handle)
            val y = yPx - handleY(handle)
            val distance = hypot(x, y)
            // The corners leave the middle of a small frame, to move it.
            val isInMiddle =
                handle != SelectionHandle.TURN &&
                    contains(xPx, yPx) &&
                    distance > minOf(halfWidth, halfHeight) / 2
            if (isInMiddle || distance > nearestDistance) continue
            nearest = handle
            nearestDistance = distance
        }
        return nearest
    }

    /** Whether a finger grabs the image there, if not a handle. To call after [update]. */
    fun contains(xPx: Float, yPx: Float): Boolean {
        val dx = (xPx - centerX).toDouble()
        val dy = (yPx - centerY).toDouble()
        return abs(turnedX(-radians, dx, dy)) <= halfWidth &&
            abs(turnedY(-radians, dx, dy)) <= halfHeight
    }

    private companion object {
        val HANDLES = SelectionHandle.entries.toTypedArray()
        const val TOP = 0
        const val BOTTOM = 1
        const val RIGHT = 2
        const val LEFT = 3
        const val SIDES = 4
    }
}
