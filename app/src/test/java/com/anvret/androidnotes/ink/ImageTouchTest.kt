package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FINGER = 0
private const val SLOP = 8f

/** At 10 px per mm, with the first page against the left and top edges of the screen. */
class ImageTouchTest {
    private val storage = FakeStrokeRepository(emptySet())
    private val pages = testPages(6)
    private val page = pages[0]

    /** 80 x 60 mm, in the middle at (100, 150) mm. */
    private val image = image(0)
    private var toolbar = CoveredArea { _, _ -> false }

    init {
        storage.images[page.id] = listOf(image)
    }

    private val session =
        testSession(storage).also {
            it.viewport.resize(2_100, 3_000, 10.0)
            it.setPages(pages)
            it.viewport.scrollBy(0f, PAGE_GAP_MM.toFloat() * 10)
            it.onViewportChanged()
        }
    private val frame =
        ImageFrame(
            session,
            SelectionFrameSizes(
                padding = 8f,
                minSide = 48f,
                handleRadius = 7f,
                handleReach = 24f,
                turnDistance = 32f,
            ),
        ) { x, y ->
            toolbar.covers(x, y)
        }
    private val cropFrame = CropFrame(session, handleRadius = 7f, handleReach = 24f)
    private val touch = ImageTouch(session, frame, SLOP, minTouchPx = 48f, cropFrame)
    private val selected
        get() = session.images.selected

    @Test
    fun `a tap selects, a second one or one beside the image drops the selection`() {
        tap(1_000f, 1_500f)
        assertEquals(image, selected!!.image)
        tap(1_000f, 1_500f)
        assertNull(selected)
        tap(1_000f, 1_500f)
        tap(100f, 100f)
        assertNull(selected)
        assertEquals("selecting is no edit", listOf(image), saved())
    }

    @Test
    fun `a scroll that starts on an image that is not selected is left to the pages`() {
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        assertFalse(touch.holdsPages)
        touch.moveTo(1_000f, 1_600f)
        assertFalse(touch.holdsPages)
        lift(1_000f, 1_500f)
        assertNull("back where it landed is no tap", selected)
    }

    @Test
    fun `a finger that stops a scroll selects nothing`() {
        touch.land(FINGER, 1_000f, 1_500f, canTap = false)
        lift(1_000f, 1_500f)
        assertNull(selected)
    }

    @Test
    fun `a drag on the selected image moves it, as one edit`() {
        select()
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        assertTrue(touch.holdsPages)
        touch.moveTo(1_010f, 1_500f)
        assertEquals("no jump by the slop", image, selected!!.shown)
        touch.moveTo(1_110f, 1_550f)
        assertEquals(110_000, selected!!.shown.centerX)
        assertEquals(155_000, selected!!.shown.centerY)
        assertEquals("not saved yet", listOf(image), saved())
        lift(1_110f, 1_550f)
        assertEquals(110_000, saved().single().centerX)
        assertNotNull("it stays selected", selected)
        assertTrue(session.history.state.value.canUndo)
    }

    @Test
    fun `a corner resizes and the outer handle turns`() {
        select()
        frame.update()
        val corner = SelectionHandle.BOTTOM_RIGHT
        drag(frame.handleX(corner), frame.handleY(corner), 200f + SLOP + 1, 150f)
        assertTrue(selected!!.image.width > image.width)
        assertEquals(4 / 3.0, selected!!.image.run { width / height.toDouble() }, 1e-3)

        frame.update()
        val x = frame.handleX(SelectionHandle.TURN)
        val y = frame.handleY(SelectionHandle.TURN)
        // From above the center to its right.
        val distance = frame.centerY - y
        drag(x, y, distance, distance)
        assertEquals(PI / 2, saved().single().rotation.toDouble(), 1e-6)
    }

    @Test
    fun `two fingers zoom, even on the selected image`() {
        select()
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        touch.landOther()
        assertFalse(touch.holdsPages)
        touch.moveTo(1_100f, 1_500f)
        lift(1_100f, 1_500f)
        assertEquals(listOf(image), saved())
        assertNotNull(selected)
    }

    @Test
    fun `a second finger during a drag does nothing, and the pages wait for the last one`() {
        select()
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        touch.moveTo(1_020f, 1_500f)
        touch.landOther()
        touch.moveTo(1_120f, 1_500f)
        touch.lift(pointerId = 5, 0f, 0f, isCanceled = false)
        assertTrue(selected!!.isChanging)
        lift(1_120f, 1_500f)
        assertEquals(110_000, saved().single().centerX)
        assertTrue(touch.holdsPages)
        touch.land(FINGER, 10f, 10f, canTap = true)
        assertFalse(touch.holdsPages)
    }

    @Test
    fun `an interrupted drag saves nothing and gives the image back its place`() {
        for (interrupt in
            listOf<() -> Unit>(
                { touch.cancel() },
                { touch.lift(FINGER, 1_200f, 1_500f, isCanceled = true) },
            )) {
            select()
            touch.land(FINGER, 1_000f, 1_500f, canTap = true)
            touch.moveTo(1_020f, 1_500f)
            touch.moveTo(1_200f, 1_500f)
            interrupt()
            assertEquals(image, selected!!.shown)
            assertEquals(listOf(image), saved())
        }
    }

    @Test
    fun `the stylus that lands on a selected image drops it and its drag`() {
        select()
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        touch.moveTo(1_020f, 1_500f)
        touch.moveTo(1_200f, 1_500f)
        assertEquals(Landing.TOOL, session.land(isOnSelection = false, isSelectionVisible = false))
        touch.cancel()
        assertNull(selected)
        assertEquals(listOf(image), saved())
        lift(1_300f, 1_500f)
        assertEquals(listOf(image), saved())
    }

    @Test
    fun `an undo during a drag wins`() {
        val session = session
        select()
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        touch.moveTo(1_020f, 1_500f)
        touch.moveTo(1_200f, 1_500f)
        session.ink.deleteImage(page.id, image)
        assertNull(selected)
        touch.moveTo(1_250f, 1_500f)
        lift(1_250f, 1_500f)
        assertNotNull(saved().single().deletedAt)
    }

    @Test
    fun `a drag ends when the image is changed under it`() {
        val moved = checkNotNull(session.ink.changeImage(page.id, image.copy(centerX = 120_000)))
        for (startsMoving in listOf(false, true)) {
            select()
            touch.land(FINGER, 1_200f, 1_500f, canTap = true)
            if (startsMoving) {
                touch.moveTo(1_220f, 1_500f)
                touch.moveTo(1_300f, 1_500f)
            }
            // What an undo from the toolbar does.
            session.ink.changeImage(page.id, saved().single().copy(centerX = 100_000))
            touch.moveTo(1_400f, 1_500f)
            touch.moveTo(1_500f, 1_500f)
            assertTrue("nor do the pages move", touch.holdsPages)
            lift(1_500f, 1_500f)
            assertEquals(100_000, saved().single().centerX)
            assertEquals(100_000, selected!!.shown.centerX)
            session.ink.changeImage(page.id, moved)
        }
    }

    @Test
    fun `an image that covers the screen has its handles on it, and can be left`() {
        show(image.copy(width = 600_000, height = 890_000))
        select()
        frame.update()
        for (handle in SelectionHandle.entries) {
            assertTrue(frame.handleX(handle) in 7f..2_093f)
            assertTrue(frame.handleY(handle) in 7f..2_993f)
            assertEquals(handle, frame.handleAt(frame.handleX(handle), frame.handleY(handle)))
        }
        tap(1_000f, 1_500f)
        assertNull(selected)
    }

    @Test
    fun `a tiny image can be moved by its middle and resized by its corners`() {
        show(image.copy(width = 200, height = 150))
        tap(1_020f, 1_500f)
        assertNotNull("from near", selected)
        frame.update()
        assertNull(frame.handleAt(frame.centerX, frame.centerY))
        assertTrue(frame.contains(frame.centerX + 20, frame.centerY))
        val corner = SelectionHandle.TOP_LEFT
        assertEquals(corner, frame.handleAt(frame.handleX(corner), frame.handleY(corner)))
    }

    @Test
    fun `the frame is turned with the image`() {
        show(image.copy(rotation = (PI / 2).toFloat()))
        select()
        frame.update()
        assertTrue(frame.contains(1_000f, 1_890f))
        assertFalse(frame.contains(1_390f, 1_500f))
        // The top left corner is at the top right now.
        assertTrue(frame.handleX(SelectionHandle.TOP_LEFT) > 1_000f)
        assertTrue(frame.handleY(SelectionHandle.TOP_LEFT) < 1_500f)
    }

    @Test
    fun `the handle that turns avoids the toolbar`() {
        select()
        frame.update()
        val above = frame.handleY(SelectionHandle.TURN)
        assertTrue(above < 1_200f)
        toolbar = CoveredArea { _, y -> abs(y - above) < 30 }
        frame.update()
        assertTrue(frame.handleY(SelectionHandle.TURN) > 1_800f)
    }

    @Test
    fun `an image beyond the edge of its page is grabbed there too`() {
        show(image.copy(centerX = 2_000))
        tap(100f, 1_500f)
        assertNotNull(selected)
        session.viewport.zoomBy(0.5f, 1_050f, 0f)
        session.onViewportChanged()
        frame.update()
        val outside = session.viewport.pageLeftPx(0) - 50
        touch.land(FINGER, outside, frame.centerY, canTap = true)
        assertTrue(touch.holdsPages)
    }

    @Test
    fun `a long press is about the image there, not a locked one`() {
        assertEquals(image, touch.imageToPress(1_000f, 1_500f)!!.image)
        assertNull(touch.imageToPress(100f, 100f))
        show(image.copy(isLocked = true))
        assertNull(touch.imageToPress(1_000f, 1_500f))
        tap(1_000f, 1_500f)
        assertNull(selected)
    }

    // Crop. The image is from (600, 1200) to (1400, 1800) px.

    @Test
    fun `a handle of the crop moves its side, and nothing is saved`() {
        startCrop()
        assertEquals(CropHandle.LEFT, cropFrame.handleAt(605f, 1_500f))
        drag(600f, 1_500f, 200f + SLOP + 1, 300f)
        assertEquals(0.25f, session.images.crop!!.left, 1e-4f)
        assertEquals(0f, session.images.crop!!.top, 0f)
        cropFrame.update()
        assertEquals("the handle follows", 800f, cropFrame.handleX(CropHandle.LEFT), 0.5f)
        // Another one, from there.
        drag(1_400f, 1_800f, -400f + SLOP + 1, 0f)
        assertEquals(0.25f, session.images.crop!!.left, 1e-4f)
        assertEquals(0.5f, session.images.crop!!.right, 1e-4f)
        assertEquals(listOf(image), saved())
        session.images.finishCrop()
        assertEquals(session.images.selected!!.image, saved().single())
        assertEquals(image.centerX, saved().single().centerX)
    }

    @Test
    fun `beside the handles of the crop, a finger scrolls and a tap does nothing`() {
        startCrop()
        for ((x, y) in listOf(1_000f to 1_500f, 100f to 100f)) {
            tap(x, y)
            touch.land(FINGER, x, y, canTap = true)
            assertFalse(touch.holdsPages)
            touch.moveTo(x + 100, y)
            lift(x + 100, y)
        }
        tap(600f, 1_500f)
        assertEquals(ImageCrop.WHOLE, session.images.crop)
        assertEquals(image, selected!!.image)
    }

    @Test
    fun `an interrupted drag gives the crop back as it was`() {
        startCrop()
        drag(600f, 1_500f, 200f, 0f)
        val crop = session.images.crop
        touch.land(FINGER, 1_400f, 1_500f, canTap = true)
        touch.moveTo(1_380f, 1_500f)
        touch.moveTo(1_200f, 1_500f)
        assertTrue(session.images.crop != crop)
        touch.cancel()
        assertEquals(crop, session.images.crop)
        touch.land(FINGER, 1_400f, 1_500f, canTap = true)
        touch.landOther()
        assertFalse("two fingers zoom", touch.holdsPages)
    }

    @Test
    fun `a drag goes on without effect once the crop is over`() {
        for (end in listOf({ session.images.finishCrop() }, { session.images.cancelCrop() })) {
            startCrop()
            touch.land(FINGER, 600f, 1_500f, canTap = true)
            touch.moveTo(620f, 1_500f)
            touch.moveTo(700f, 1_500f)
            end()
            val state = saved()
            touch.moveTo(900f, 1_500f)
            assertTrue(touch.holdsPages)
            lift(900f, 1_500f)
            assertEquals(state, saved())
            assertFalse(selected!!.isChanging)
            show(image)
        }
    }

    @Test
    fun `the handles of the crop are turned with the image and stay on screen`() {
        show(image.copy(rotation = (PI / 2).toFloat()))
        startCrop()
        assertEquals("at the top right", 1_300f, cropFrame.handleX(CropHandle.TOP_LEFT), 0.5f)
        assertEquals(1_100f, cropFrame.handleY(CropHandle.TOP_LEFT), 0.5f)
        drag(1_000f, 1_100f, 0f, 200f + SLOP + 1)
        assertEquals(0.25f, session.images.crop!!.left, 0.02f)
        session.images.cancelCrop()
        show(image.copy(width = 600_000, height = 890_000))
        startCrop()
        for (handle in CropHandle.entries) {
            val x = cropFrame.handleX(handle)
            val y = cropFrame.handleY(handle)
            assertTrue(x in 7f..2_093f && y in 7f..2_993f)
            assertEquals(handle, cropFrame.handleAt(x, y))
        }
    }

    @Test
    fun `a side off the screen comes to its handle when it is dragged`() {
        // From -900 to 2900 px, and from 0 to 3000 px, on a screen of 2100 px.
        show(image.copy(width = 380_000, height = 300_000))
        startCrop()
        val x = cropFrame.handleX(CropHandle.LEFT)
        assertEquals(7f, x, 0f)
        touch.land(FINGER, x, 1_500f, canTap = true)
        assertEquals("not before the finger moves", ImageCrop.WHOLE, session.images.crop)
        touch.moveTo(x + SLOP + 1, 1_500f)
        cropFrame.update()
        assertEquals("on screen", x, centerOf(CropHandle.LEFT), 0.5f)
        assertEquals(1f, session.images.crop!!.right, 0f)
        touch.moveTo(x + SLOP + 1 + 300, 1_500f)
        cropFrame.update()
        assertEquals("under the finger", x + 300, centerOf(CropHandle.LEFT), 0.5f)
        touch.cancel()
        assertEquals(ImageCrop.WHOLE, session.images.crop)
    }

    /** Where the side really is. */
    private fun centerOf(handle: CropHandle) = cropFrame.handleX(handle) - cropFrame.shiftX(handle)

    @Test
    fun `a small crop only has its corners`() {
        show(image.copy(width = 5_000, height = 5_000))
        startCrop()
        assertFalse(cropFrame.isShown(CropHandle.TOP))
        assertEquals(CropHandle.TOP_LEFT, cropFrame.handleAt(970f, 1_470f))
    }

    @Test
    fun `a crop scrolled off the screen has no handles`() {
        startCrop()
        session.viewport.scrollBy(0f, 1_900f)
        session.onViewportChanged()
        assertTrue(cropFrame.update())
        assertTrue(CropHandle.entries.none { cropFrame.isShown(it) })
        assertNull(cropFrame.handleAt(600f, 7f))
        assertTrue("it is still there", session.images.isCropping.value)
    }

    // Locked images

    @Test
    fun `a locked image leaves every touch to the pages and to the image under it`() {
        val locked = image(1).copy(isLocked = true)
        open(image, locked)
        assertEquals("through the locked one", image, touch.imageToPress(1_000f, 1_500f)!!.image)
        tap(1_000f, 1_500f)
        assertEquals(image, selected!!.image)
        open(locked)
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        assertFalse(touch.holdsPages)
        touch.landOther()
        assertFalse(touch.holdsPages)
        assertNull(touch.imageToPress(1_000f, 1_500f))
    }

    @Test
    fun `a tap unlocks the topmost locked image, even under one that is not locked`() {
        open(
            image.copy(isLocked = true),
            image(1).copy(isLocked = true),
            image(2),
            image(3).copy(isLocked = true, centerX = 20_000, centerY = 40_000),
        )
        session.unlocking.start(page)
        assertEquals(3, session.unlocking.images.size)
        tap(1_000f, 1_500f)
        assertEquals(listOf(true, false, false, true), saved().map { it.isLocked })
        assertNull("it selects nothing", selected)
        tap(1_000f, 1_500f)
        assertEquals(listOf(false, false, false, true), saved().map { it.isLocked })
        // It goes past the left edge of the page, and of the screen.
        tap(5f, 400f)
        assertFalse(saved().any { it.isLocked })
        assertFalse("none is left", session.unlocking.isActive.value)
        tap(1_000f, 1_500f)
        assertEquals("as usual again", image(2).id, selected!!.image.id)
    }

    @Test
    fun `while images are unlocked, a drag scrolls and a tap beside them ends it`() {
        val locked = image.copy(isLocked = true)
        open(locked, image(1).copy(isLocked = true))
        session.unlocking.start(page)
        touch.land(FINGER, 1_000f, 1_500f, canTap = true)
        touch.moveTo(1_000f, 1_600f)
        assertFalse(touch.holdsPages)
        lift(1_000f, 1_600f)
        assertTrue(session.unlocking.isActive.value)
        tap(100f, 100f)
        assertFalse(session.unlocking.isActive.value)
        assertTrue(saved().all { it.isLocked })
    }

    private fun startCrop() {
        select()
        session.images.startCrop()
        cropFrame.update()
    }

    /** Replaces the image of the page. */
    private fun show(image: PageImage) {
        session.ink.changeImage(page.id, image)
    }

    /** The page as if it had been opened with these images. */
    private fun open(vararg images: PageImage) {
        session.setPages(emptyList())
        storage.images[page.id] = images.toList()
        session.setPages(pages)
        session.viewport.scrollBy(0f, PAGE_GAP_MM.toFloat() * 10)
        session.onViewportChanged()
    }

    private fun saved() = storage.images.getValue(page.id)

    private fun select() = session.images.select(page, image.id)

    private fun tap(x: Float, y: Float) {
        touch.land(FINGER, x, y, canTap = true)
        lift(x, y)
    }

    private fun drag(x: Float, y: Float, dx: Float, dy: Float) {
        touch.land(FINGER, x, y, canTap = true)
        touch.moveTo(x + SLOP + 1, y)
        touch.moveTo(x + dx, y + dy)
        lift(x + dx, y + dy)
    }

    private fun lift(x: Float, y: Float) = touch.lift(FINGER, x, y, isCanceled = false)
}
