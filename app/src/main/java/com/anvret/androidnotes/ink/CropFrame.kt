package com.anvret.androidnotes.ink

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A handle of the crop: a corner, or the middle of a side. [x] and [y] tell which sides it moves:
 * -1 the left or the top one, 1 the right or the bottom one, 0 none.
 */
enum class CropHandle(val x: Int, val y: Int) {
    TOP_LEFT(-1, -1),
    TOP_RIGHT(1, -1),
    BOTTOM_LEFT(-1, 1),
    BOTTOM_RIGHT(1, 1),
    TOP(0, -1),
    BOTTOM(0, 1),
    LEFT(-1, 0),
    RIGHT(1, 0);

    val isCorner: Boolean
        get() = x != 0 && y != 0
}

/** Those of the sides are only shown when there is room for them between the corners. */
private const val SIDE_HANDLE_REACHES = 4

/**
 * The crop being chosen for the selected image, in view pixels: the whole image, the rectangle that
 * is kept, and its handles. All of it is turned like the image. [update] never allocates. Main
 * thread only.
 *
 * @param handleReach how near a handle a finger grabs it
 */
class CropFrame(
    private val session: EditorSession,
    val handleRadius: Float,
    private val handleReach: Float,
) {
    /** The middle of the whole image, around which everything is turned by [degrees]. */
    var centerX = 0f
        private set

    var centerY = 0f
        private set

    var degrees = 0f
        private set

    // From the center to the sides of the whole image, before the rotation.
    var halfWidth = 0f
        private set

    var halfHeight = 0f
        private set

    // The rectangle, from the same center, before the rotation.
    var left = 0f
        private set

    var top = 0f
        private set

    var right = 0f
        private set

    var bottom = 0f
        private set

    /** Whether a part of the rectangle can be seen. Without one, it has no handles. */
    private var hasHandles = false

    // By handle.
    private val handlesX = FloatArray(HANDLES.size)
    private val handlesY = FloatArray(HANDLES.size)
    // From the corner or the side to its handle: not 0 when this one is kept on screen.
    private val shiftsX = FloatArray(HANDLES.size)
    private val shiftsY = FloatArray(HANDLES.size)
    private var radians = 0.0

    /** Follows the image, the crop and the viewport. False if there is no crop on screen. */
    fun update(): Boolean {
        val selected = session.images.selected ?: return false
        val crop = session.images.crop ?: return false
        val index = session.visiblePageIndex(selected.page.id)
        if (index == PageLayout.NO_PAGE) return false
        val image = selected.image
        val scale = session.viewport.pixelsPerMm / MICROMETERS_PER_MM
        centerX = session.viewport.pageLeftPx(index) + (image.centerX * scale).toFloat()
        centerY = session.viewport.pageTopPx(index) + (image.centerY * scale).toFloat()
        radians = image.rotation.toDouble()
        degrees = (radians * 180 / PI).toFloat()
        val width = (image.width * scale).toFloat()
        val height = (image.height * scale).toFloat()
        halfWidth = width / 2
        halfHeight = height / 2
        left = (crop.left - 0.5f) * width
        top = (crop.top - 0.5f) * height
        right = (crop.right - 0.5f) * width
        bottom = (crop.bottom - 0.5f) * height
        for (place in handlesX.indices) placeHandle(place)
        hasHandles = isRectangleOnScreen()
        return true
    }

    private fun isRectangleOnScreen(): Boolean {
        val middleX = (left + right) / 2.0
        val middleY = (top + bottom) / 2.0
        val x = centerX + turnedX(radians, middleX, middleY)
        val y = centerY + turnedY(radians, middleX, middleY)
        // Around the turned rectangle.
        val cos = abs(cos(radians)) / 2
        val sin = abs(sin(radians)) / 2
        val reachX = cos * (right - left) + sin * (bottom - top)
        val reachY = sin * (right - left) + cos * (bottom - top)
        return x + reachX > 0 &&
            x - reachX < session.viewport.widthPx &&
            y + reachY > 0 &&
            y - reachY < session.viewport.heightPx
    }

    /** On screen, even if its corner is not: an image can be larger than the screen. */
    private fun placeHandle(place: Int) {
        val handle = HANDLES[place]
        val x = if (handle.x < 0) left else if (handle.x > 0) right else (left + right) / 2
        val y = if (handle.y < 0) top else if (handle.y > 0) bottom else (top + bottom) / 2
        val realX = centerX + turnedX(radians, x.toDouble(), y.toDouble()).toFloat()
        val realY = centerY + turnedY(radians, x.toDouble(), y.toDouble()).toFloat()
        handlesX[place] = onScreen(realX, session.viewport.widthPx.toFloat())
        handlesY[place] = onScreen(realY, session.viewport.heightPx.toFloat())
        shiftsX[place] = handlesX[place] - realX
        shiftsY[place] = handlesY[place] - realY
    }

    private fun onScreen(place: Float, length: Float) =
        maxOf(handleRadius, minOf(place, length - handleRadius))

    // To call after [update].

    fun isShown(handle: CropHandle): Boolean {
        if (!hasHandles) return false
        if (handle.isCorner) return true
        val side = if (handle.x == 0) right - left else bottom - top
        return side >= SIDE_HANDLE_REACHES * handleReach
    }

    fun handleX(handle: CropHandle): Float = handlesX[handle.ordinal]

    fun handleY(handle: CropHandle): Float = handlesY[handle.ordinal]

    /** How far the handle is from what it moves, when that is not on screen. */
    fun shiftX(handle: CropHandle): Float = shiftsX[handle.ordinal]

    fun shiftY(handle: CropHandle): Float = shiftsY[handle.ordinal]

    /** The handle a finger grabs there, or null. */
    fun handleAt(xPx: Float, yPx: Float): CropHandle? {
        var nearest: CropHandle? = null
        var nearestDistance = handleReach
        for (handle in HANDLES) {
            val distance = hypot(xPx - handleX(handle), yPx - handleY(handle))
            if (!isShown(handle) || distance > nearestDistance) continue
            nearest = handle
            nearestDistance = distance
        }
        return nearest
    }

    private companion object {
        val HANDLES = CropHandle.entries.toTypedArray()
    }
}
