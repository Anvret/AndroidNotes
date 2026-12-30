package com.anvret.androidnotes.ink

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StylusButtonsTest {
    @Test
    fun `the main button gives the eraser, the second one the lasso`() {
        assertEquals(false to false, held(0))
        assertEquals(true to false, held(MotionEvent.BUTTON_STYLUS_PRIMARY))
        assertEquals(false to true, held(MotionEvent.BUTTON_STYLUS_SECONDARY))
        val both = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY
        assertEquals(true to true, held(both))
        assertEquals("a mouse button", false to false, held(MotionEvent.BUTTON_PRIMARY))
    }

    @Test
    fun `a tip that became an eraser is the main button`() {
        assertEquals(true to false, held(0, MotionEvent.TOOL_TYPE_ERASER))
        assertTrue(StylusButtons.isStylus(MotionEvent.TOOL_TYPE_ERASER))
        assertTrue(StylusButtons.isStylus(MotionEvent.TOOL_TYPE_STYLUS))
        assertFalse(StylusButtons.isStylus(MotionEvent.TOOL_TYPE_FINGER))
    }

    private fun held(buttonState: Int, toolType: Int = MotionEvent.TOOL_TYPE_STYLUS) =
        StylusButtons.holdsEraser(buttonState, toolType) to StylusButtons.holdsLasso(buttonState)
}
