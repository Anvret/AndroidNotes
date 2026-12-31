package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** An image under a finger, on this page. */
class TouchedImage(val page: Page, val image: PageImage)

/**
 * What the first finger of a touch does to the images: a tap selects one, a drag that starts on the
 * selected one or on its handles changes it. Anything else is left to the pages: a finger that
 * lands on an image which is not selected scrolls, like everywhere.
 *
 * A second finger that lands before the image moved gives the touch to the pages, to zoom. Later,
 * it does nothing. The stylus always writes: it gives up what the finger does, which may be the
 * palm. Nothing is saved before the end of the drag, and nothing at all if it is given up.
 *
 * While the selected image is cropped, only a drag on a handle of the [cropFrame] is for it: a tap
 * does nothing, so that the crop is not lost by accident. The end of the drag saves nothing.
 *
 * The view sends the pointers that are not ignored. Main thread only.
 *
 * @param minTouchPx the smallest side of what a finger can hit, for a tiny image
 */
class ImageTouch(
    private val session: EditorSession,
    private val frame: ImageFrame,
    private val touchSlopPx: Float,
    private val minTouchPx: Float,
    private val cropFrame: CropFrame,
) {
    private enum class State {
        /** The touch is not for the images. */
        NONE,
        /** On nothing that can be dragged: still a tap if it stays in place. */
        TAP,
        /** On the selected image: still a tap, a pinch or a long press. */
        GRABBED,
        CHANGING,
        /** The change ended before the last finger is lifted. */
        ENDED,
    }

    private var state = State.NONE
    private val images = session.images

    /** The selection when the finger landed. Another object if the image was changed since. */
    private var grabbed: SelectedImage? = null

    /** What is grabbed. Null: the image itself. */
    private var handle: SelectionHandle? = null

    /** The handle of the crop that is grabbed, and the crop when the finger landed. */
    private var cropHandle: CropHandle? = null
    private var grabbedCrop: ImageCrop? = null

    /** The crop the drag starts from: [grabbedCrop], with its sides at the handle. */
    private var draggedCrop: ImageCrop? = null

    /** The first pointer of the last touch. */
    var pointerId = 0
        private set

    private var canTap = false

    // Where the finger landed, then where the change started.
    private var startX = 0f
    private var startY = 0f

    /** Whether the fingers must not move the pages. */
    val holdsPages: Boolean
        get() = state == State.GRABBED || state == State.CHANGING || state == State.ENDED

    /** The first pointer of a touch, if it is a finger. [canTap] is false if it stops a scroll. */
    fun land(pointerId: Int, x: Float, y: Float, canTap: Boolean) {
        cancel()
        this.pointerId = pointerId
        this.canTap = canTap
        startX = x
        startY = y
        grabbed = images.selected
        grabbedCrop = images.crop
        if (images.crop != null) {
            cropHandle = if (cropFrame.update()) cropFrame.handleAt(x, y) else null
            state = if (cropHandle != null) State.GRABBED else State.NONE
            return
        }
        val isOnSelected = frame.update() && frame.hasHandles
        handle = if (isOnSelected) frame.handleAt(x, y) else null
        val isGrabbed = handle != null || (isOnSelected && frame.contains(x, y))
        state = if (isGrabbed) State.GRABBED else State.TAP
    }

    /** Another finger lands, even an ignored one. */
    fun landOther() {
        if (state == State.TAP || state == State.GRABBED) state = State.NONE
    }

    /** The first finger moved. */
    fun moveTo(x: Float, y: Float) {
        // An undo moved the image or took it away: the drag must not bring it back.
        val isCropOver = grabbedCrop != null && images.crop == null
        if (holdsPages && (images.selected !== grabbed || isCropOver)) state = State.ENDED
        when (state) {
            State.TAP -> if (isFar(x, y)) state = State.NONE
            State.GRABBED ->
                if (isFar(x, y)) {
                    state = State.CHANGING
                    // From here, so that the image does not jump. A turn needs the first place.
                    if (grabbedCrop != null || handle != SelectionHandle.TURN) {
                        startX = x
                        startY = y
                    }
                    startCropDrag()
                }
            State.CHANGING -> change(x, y)
            State.NONE,
            State.ENDED -> {}
        }
    }

    /**
     * What is dragged comes to its handle if it is off the screen: the finger must see what it
     * does. Nothing moves in the other cases.
     */
    private fun startCropDrag() {
        val crop = grabbedCrop ?: return
        val handle = cropHandle ?: return
        val image = images.selected?.image ?: return
        val scale = MICROMETERS_PER_MM / session.viewport.pixelsPerMm
        val shiftX = cropFrame.shiftX(handle)
        val shiftY = cropFrame.shiftY(handle)
        draggedCrop =
            if (shiftX == 0f && shiftY == 0f) crop
            else image.cropMovedBy(crop, handle, shiftX * scale, shiftY * scale)
        draggedCrop?.let(images::previewCrop)
    }

    private fun isFar(x: Float, y: Float) = hypot(x - startX, y - startY) > touchSlopPx

    private fun change(x: Float, y: Float) {
        val selected = images.selected ?: return
        val page = selected.page
        val scale = MICROMETERS_PER_MM / session.viewport.pixelsPerMm
        val dx = (x - startX) * scale
        val dy = (y - startY) * scale
        val crop = draggedCrop
        if (grabbedCrop != null) {
            val handle = cropHandle ?: return
            if (crop == null) return
            images.previewCrop(selected.image.cropMovedBy(crop, handle, dx, dy))
            return
        }
        when (val handle = handle) {
            null -> images.preview { it.movedBy(dx, dy, page.size) }
            SelectionHandle.TURN -> {
                // The middle of the image stays in place.
                if (!frame.update()) return
                val from = angleOf(startX, startY)
                val degrees = (angleOf(x, y) - from) * 180 / PI
                images.preview { it.turnedBy(degrees, page.size) }
            }
            else -> images.preview { it.resizedBy(handle, dx, dy, page.size) }
        }
    }

    private fun angleOf(x: Float, y: Float) =
        atan2((y - frame.centerY).toDouble(), (x - frame.centerX).toDouble())

    /** A finger is lifted. [isCanceled] if the system took it for something else. */
    fun lift(pointerId: Int, x: Float, y: Float, isCanceled: Boolean) {
        if (pointerId != this.pointerId) return
        if (isCanceled) {
            cancel()
            return
        }
        // The last place may come only now.
        moveTo(x, y)
        when (state) {
            State.TAP,
            State.GRABBED -> {
                state = State.NONE
                if (canTap && grabbedCrop == null) tap(x, y)
            }
            State.CHANGING -> {
                state = State.ENDED
                if (grabbedCrop == null) images.finishChange()
            }
            State.NONE,
            State.ENDED -> {}
        }
    }

    /**
     * The touch is something else: the stylus, a long press, a scroll the system took. The image is
     * back in place, or the crop as it was when the finger landed.
     */
    fun cancel() {
        if (state == State.CHANGING) {
            val crop = grabbedCrop
            // Another image, or none, has its own crop.
            if (crop == null) images.cancelChange()
            else if (images.selected === grabbed) images.previewCrop(crop)
        }
        state = State.NONE
    }

    /**
     * Selects the image there, or drops the selection: beside the images, or on the same one. When
     * the locked images are shown, unlocks one instead.
     */
    private fun tap(x: Float, y: Float) {
        val unlockingPage = session.unlocking.page
        if (unlockingPage != null) {
            // Where the image goes past the edges of its page too: its frame is shown there.
            val point = session.pointOnPage(unlockingPage.id, x, y) ?: return
            session.unlocking.tap(point.x, point.y, minTouchMm)
            return
        }
        val touched = imageAt(x, y)
        // Otherwise an image that fills the screen could not be left, nor the page scrolled.
        val isSame = touched != null && touched.image.id == images.selected?.image?.id
        if (touched == null || isSame) images.clear()
        else images.select(touched.page, touched.image.id)
    }

    private val minTouchMm: Float
        get() = minTouchPx / session.viewport.pixelsPerMm.toFloat()

    /** The image a finger touches there, if it can be changed. */
    fun imageAt(xPx: Float, yPx: Float): TouchedImage? {
        val page = session.pages.getOrNull(session.viewport.pageAt(xPx, yPx)) ?: return null
        val ink = session.ink.pageInk(page.id) ?: return null
        if (ink.images.isEmpty() || ink.readOnly != null) return null
        val point = session.pointOnPage(page.id, xPx, yPx) ?: return null
        return ink.images.imageAt(point.x, point.y, minTouchMm)?.let { TouchedImage(page, it) }
    }

    /** What a long press is about: the image that is grabbed, or the one under the finger. */
    fun imageToPress(xPx: Float, yPx: Float): TouchedImage? {
        val grabbed = images.selected?.takeIf { state == State.GRABBED && handle != null }
        return grabbed?.let { TouchedImage(it.page, it.image) } ?: imageAt(xPx, yPx)
    }
}
