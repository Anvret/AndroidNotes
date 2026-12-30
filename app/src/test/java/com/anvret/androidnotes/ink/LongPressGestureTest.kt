package com.anvret.androidnotes.ink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongPressGestureTest {
    private val gesture =
        LongPressGesture(touchSlopPx = 10f).apply { start(100f, 100f, canPress = true) }

    @Test
    fun `a finger held on a page is a long press, even if it trembles`() {
        gesture.move(106f, 108f)
        assertTrue(gesture.timeout(isOnPage = true))
    }

    @Test
    fun `a finger that moved is not, even if it comes back`() {
        gesture.move(100f, 111f)
        gesture.move(100f, 100f)

        assertFalse(gesture.isPending)
        assertFalse(gesture.timeout(isOnPage = true))
    }

    @Test
    fun `a second pointer, a lift or a cancel stops it`() {
        gesture.cancel()
        assertFalse(gesture.timeout(isOnPage = true))
    }

    @Test
    fun `the stylus never makes one`() {
        gesture.start(100f, 100f, canPress = false)
        assertFalse(gesture.timeout(isOnPage = true))
    }

    @Test
    fun `outside the pages nothing happens and the finger can still scroll`() {
        assertFalse(gesture.timeout(isOnPage = false))
        assertFalse(gesture.isDone)
        assertFalse(gesture.isPending)
    }

    @Test
    fun `after a long press the fingers do nothing until the next touch`() {
        gesture.timeout(isOnPage = true)
        gesture.move(300f, 300f)
        gesture.cancel()
        assertTrue(gesture.isDone)
        assertFalse(gesture.timeout(isOnPage = true))

        gesture.start(100f, 100f, canPress = true)
        assertFalse(gesture.isDone)
        assertTrue(gesture.isPending)
    }
}
