package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewPageSwipeTest {
    private val swipe = NewPageSwipe(restPx = 40f)

    @Test
    fun `the first swipe rests on the invitation, the second one creates the page`() {
        assertFalse(swipe(100f))
        assertTrue(swipe.isInviting)
        assertEquals(40f, swipe.overscrollPx, 0f)
        assertEquals(40f, swipe.targetPx, 0f)

        assertTrue(swipe(100f))
        assertFalse(swipe.isInviting)
        assertEquals(0f, swipe.targetPx, 0f)
    }

    @Test
    fun `one swipe never creates a page, however long it is`() {
        swipe.start()
        repeat(50) { swipe.drag(100f, roomPx = 0f) }
        assertEquals(40f, swipe.overscrollPx, 0f)
        assertFalse(swipe.release())
        // Nothing more without a new touch.
        assertFalse(swipe.release())
    }

    @Test
    fun `after a page is created, two more swipes are needed`() {
        swipe(100f)
        assertTrue(swipe(100f))
        swipe.reset()

        assertFalse(swipe(100f))
        assertTrue(swipe(100f))
    }

    @Test
    fun `a swipe scrolls to the end first, then opens the background`() {
        swipe.start()
        assertEquals(30f, swipe.drag(30f, roomPx = 50f), 0f)
        assertEquals(0f, swipe.overscrollPx, 0f)
        assertEquals(20f, swipe.drag(45f, roomPx = 20f), 0f)
        assertEquals(25f, swipe.overscrollPx, 0f)
    }

    @Test
    fun `a short first swipe closes again`() {
        assertFalse(swipe(15f))
        assertFalse(swipe.isInviting)
        assertEquals(0f, swipe.targetPx, 0f)
    }

    @Test
    fun `a short second swipe keeps the invitation`() {
        swipe(100f)
        assertFalse(swipe(15f))
        assertTrue(swipe.isInviting)
    }

    @Test
    fun `a tap keeps the invitation`() {
        swipe(100f)
        swipe.start()
        assertFalse(swipe.release())
        assertTrue(swipe.isInviting)
    }

    @Test
    fun `scrolling back closes the background before the pages move`() {
        swipe(100f)
        swipe.start()
        assertEquals(0f, swipe.drag(-30f, roomPx = 0f), 0f)
        assertEquals(10f, swipe.overscrollPx, 0f)
        assertEquals(-20f, swipe.drag(-30f, roomPx = 0f), 0f)
        assertEquals(0f, swipe.overscrollPx, 0f)
        assertFalse(swipe.isInviting)
    }

    @Test
    fun `a small swipe back removes the invitation`() {
        swipe(100f)
        assertFalse(swipe(-10f))
        assertFalse(swipe.isInviting)
    }

    @Test
    fun `going back to the pages then past the end again is a first swipe`() {
        swipe(100f)
        swipe.start()
        swipe.drag(-60f, roomPx = 0f)
        swipe.drag(200f, roomPx = 20f)
        assertEquals(40f, swipe.overscrollPx, 0f)

        assertFalse(swipe.release())
        assertTrue(swipe.isInviting)
    }

    @Test
    fun `a pinch cancels the swipe until the next touch`() {
        swipe(100f)
        swipe.start()
        swipe.drag(35f, roomPx = 0f)
        swipe.cancel()

        assertEquals(50f, swipe.drag(50f, roomPx = 0f), 0f)
        assertFalse(swipe.release())
        assertFalse(swipe.isInviting)
        assertEquals(0f, swipe.targetPx, 0f)
    }

    @Test
    fun `a palm next to the stylus keeps the invitation but creates nothing`() {
        swipe(100f)
        swipe.start()
        swipe.ignoreTouch()

        assertEquals(100f, swipe.drag(100f, roomPx = 0f), 0f)
        assertEquals(40f, swipe.overscrollPx, 0f)
        assertFalse(swipe.release())
        assertTrue(swipe.isInviting)
    }

    @Test
    fun `an ignored finger that scrolls back closes the background`() {
        swipe(100f)
        swipe.start()
        swipe.ignoreTouch()

        assertEquals(-20f, swipe.drag(-60f, roomPx = 0f), 0f)
        assertEquals(0f, swipe.overscrollPx, 0f)
        assertFalse(swipe.release())
        assertFalse(swipe.isInviting)
    }

    @Test
    fun `a second swipe can start while the first one still settles`() {
        swipe.start()
        swipe.drag(25f, roomPx = 0f)
        swipe.release()
        swipe.animateTo(30f)

        assertTrue(swipe(20f))
    }

    /** One whole swipe at the end of the pages, then its animation. */
    private fun swipe(distancePx: Float): Boolean {
        swipe.start()
        swipe.drag(distancePx, roomPx = 0f)
        val creates = swipe.release()
        swipe.animateTo(swipe.targetPx)
        return creates
    }
}
