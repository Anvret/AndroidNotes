package com.anvret.androidnotes.ink

import android.view.MotionEvent
import com.anvret.androidnotes.model.StylusButtonMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MAIN = MotionEvent.BUTTON_STYLUS_PRIMARY
private const val SECOND = MotionEvent.BUTTON_STYLUS_SECONDARY

class StylusButtonReaderTest {
    private val tools = ToolSwitch()
    private val reader = StylusButtonReader(tools)

    private val tool
        get() = tools.tool.value

    @Test
    fun `touches and hover tell the buttons of a stylus without button events`() {
        hover(MAIN)
        assertEquals(Tool.ERASER, tool)
        hover(0)
        assertEquals(Tool.PEN, tool)
        send(MotionEvent.ACTION_DOWN, SECOND)
        assertEquals(Tool.LASSO, tool)
        send(MotionEvent.ACTION_MOVE, 0)
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `other pointers say nothing`() {
        hover(MAIN)
        assertFalse(send(MotionEvent.ACTION_DOWN, 0, MotionEvent.TOOL_TYPE_FINGER))
        assertFalse(send(MotionEvent.ACTION_HOVER_EXIT, 0, MotionEvent.TOOL_TYPE_MOUSE))
        assertEquals(Tool.ERASER, tool)
        assertTrue(hover(MAIN))
    }

    @Test
    fun `a cancel says nothing of the buttons`() {
        tools.mode = StylusButtonMode.PRESS
        hover(MAIN)
        send(MotionEvent.ACTION_CANCEL, 0)
        hover(MAIN)
        assertEquals("not a second press", Tool.ERASER, tool)
    }

    @Test
    fun `an old hover event after a press does not cancel it`() {
        tools.mode = StylusButtonMode.PRESS
        hover(0)
        send(MotionEvent.ACTION_BUTTON_PRESS, MAIN)
        // What Compose sends again after the layout of the toolbar.
        hover(0)
        assertEquals(Tool.ERASER, tool)
        hover(MAIN)
        send(MotionEvent.ACTION_DOWN, MAIN)
        assertEquals(Tool.ERASER, tool)
    }

    @Test
    fun `an old hover event does not change the tool of a button that is held`() {
        var changes = 0
        tools.onChanged = { changes++ }
        send(MotionEvent.ACTION_BUTTON_PRESS, MAIN)
        hover(0)
        hover(MAIN)
        assertEquals(1, changes)
        send(MotionEvent.ACTION_BUTTON_RELEASE, 0)
        hover(MAIN)
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a touch corrects a release that never came`() {
        send(MotionEvent.ACTION_BUTTON_PRESS, MAIN)
        send(MotionEvent.ACTION_DOWN, 0)
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `out of range nothing is held, and the first hover event back is believed`() {
        send(MotionEvent.ACTION_BUTTON_PRESS, MAIN)
        send(MotionEvent.ACTION_HOVER_EXIT, MAIN)
        assertEquals(Tool.PEN, tool)
        send(MotionEvent.ACTION_HOVER_ENTER, SECOND)
        assertEquals(Tool.LASSO, tool)
        send(MotionEvent.ACTION_HOVER_EXIT, SECOND)
        send(MotionEvent.ACTION_HOVER_ENTER, 0)
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a lifted stylus may be away until its next event`() {
        send(MotionEvent.ACTION_DOWN, MAIN)
        assertFalse(reader.mayBeAway)
        send(MotionEvent.ACTION_UP, MAIN, isLifted = true)
        assertTrue(reader.mayBeAway)
        assertEquals("it may still hover", Tool.ERASER, tool)
        hover(MAIN)
        assertFalse(reader.mayBeAway)

        send(MotionEvent.ACTION_UP, MAIN, isLifted = true)
        reader.leave()
        assertEquals(Tool.PEN, tool)
        assertFalse(reader.mayBeAway)
    }

    @Test
    fun `a tip that becomes an eraser is read in hover too`() {
        send(MotionEvent.ACTION_BUTTON_PRESS, SECOND)
        send(MotionEvent.ACTION_BUTTON_RELEASE, 0)
        hover(0, MotionEvent.TOOL_TYPE_ERASER)
        assertEquals(Tool.ERASER, tool)
        hover(0)
        assertEquals(Tool.PEN, tool)
    }

    private fun hover(buttonState: Int, toolType: Int = MotionEvent.TOOL_TYPE_STYLUS) =
        send(MotionEvent.ACTION_HOVER_MOVE, buttonState, toolType)

    private fun send(
        action: Int,
        buttonState: Int,
        toolType: Int = MotionEvent.TOOL_TYPE_STYLUS,
        isLifted: Boolean = false,
    ) = reader.read(action, buttonState, toolType, isLifted)
}
