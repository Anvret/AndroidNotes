package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanZoomGestureTest {
    private val gesture = PanZoomGesture(touchSlopPx = 10f).apply { start(100f, 100f) }

    @Test
    fun `a finger that trembles does not scroll`() {
        assertFalse(gesture.move(105f, 105f, 0f))
        assertFalse(gesture.isMoving)
    }

    @Test
    fun `a scroll starts without a jump, then follows the finger`() {
        assertFalse(gesture.move(100f, 120f, 0f))
        assertTrue(gesture.move(101f, 125f, 0f))
        assertEquals(1f, gesture.stepX, 0f)
        assertEquals(5f, gesture.stepY, 0f)
        assertEquals(1f, gesture.stepZoom, 0f)
    }

    @Test
    fun `a second finger does not move the pages`() {
        gesture.move(100f, 120f, 0f)
        gesture.changeFingers(300f, 120f, 200f)

        assertTrue(gesture.move(300f, 120f, 200f))
        assertEquals(0f, gesture.stepX, 0f)
        assertEquals(1f, gesture.stepZoom, 0f)
    }

    @Test
    fun `spreading two fingers in place zooms`() {
        gesture.changeFingers(300f, 100f, 100f)

        assertFalse(gesture.move(300f, 100f, 120f))
        assertTrue(gesture.move(300f, 100f, 180f))
        assertEquals(1.5f, gesture.stepZoom, 0f)
        assertEquals(0f, gesture.stepX, 0f)
    }

    @Test
    fun `a new touch is a tap again until it moves`() {
        gesture.move(100f, 200f, 0f)
        assertTrue(gesture.isMoving)

        gesture.start(50f, 50f)

        assertFalse(gesture.isMoving)
    }
}
