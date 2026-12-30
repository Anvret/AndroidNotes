package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StylusButtonMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSwitchTest {
    private val tools = ToolSwitch()

    private val tool
        get() = tools.tool.value

    // Without a button

    @Test
    fun `without a button, the stylus has the tool of the toolbar`() {
        assertEquals(Tool.PEN, tool)
        tools.choose(Tool.HIGHLIGHTER)
        assertEquals(Tool.HIGHLIGHTER, tool)
        hold()
        gesture { assertEquals(Tool.HIGHLIGHTER, tool) }
        assertEquals(Tool.HIGHLIGHTER, tool)
    }

    @Test
    fun `only a change of tool is told`() {
        var changes = 0
        tools.onChanged = { changes++ }
        repeat(5) { hold() }
        gesture { repeat(5) { hold() } }
        assertEquals(0, changes)
        repeat(5) { hold(eraser = true) }
        gesture { repeat(5) { hold(eraser = true) } }
        assertEquals(1, changes)
        hold()
        assertEquals(2, changes)
    }

    // Hold

    @Test
    fun `a button gives its tool while it is held`() {
        hold(eraser = true)
        assertEquals(Tool.ERASER, tool)
        repeat(2) { gesture { assertEquals(Tool.ERASER, tool) } }
        assertEquals("still held", Tool.ERASER, tool)
        hold()
        assertEquals(Tool.PEN, tool)
        hold(lasso = true)
        assertEquals(Tool.LASSO, tool)
        hold()
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a button released during a gesture leaves it its tool`() {
        hold(eraser = true)
        gesture {
            hold()
            assertEquals(Tool.ERASER, tool)
        }
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a button pressed during a gesture waits for its end`() {
        gesture {
            hold(eraser = true)
            assertEquals(Tool.PEN, tool)
        }
        assertEquals(Tool.ERASER, tool)

        hold()
        gesture {
            hold(eraser = true)
            hold()
        }
        assertEquals("released too", Tool.PEN, tool)
    }

    @Test
    fun `with both buttons, the last one pressed wins`() {
        hold(eraser = true)
        hold(eraser = true, lasso = true)
        assertEquals(Tool.LASSO, tool)
        hold(eraser = true)
        assertEquals("the other one is still held", Tool.ERASER, tool)
        hold()
        hold(lasso = true)
        hold(eraser = true, lasso = true)
        assertEquals(Tool.ERASER, tool)
        hold(lasso = true)
        assertEquals(Tool.LASSO, tool)
        hold()
        hold(eraser = true, lasso = true)
        assertEquals("at once", Tool.ERASER, tool)
    }

    @Test
    fun `a tool chosen while a button is held comes after it`() {
        hold(eraser = true)
        tools.choose(Tool.HIGHLIGHTER)
        assertEquals(Tool.ERASER, tool)
        gesture {
            tools.choose(Tool.LASSO)
            assertEquals(Tool.ERASER, tool)
        }
        hold()
        assertEquals(Tool.LASSO, tool)
    }

    @Test
    fun `a release that is never told does not keep the tool`() {
        hold(eraser = true)
        tools.leave()
        assertEquals(Tool.PEN, tool)
        hold()
        assertEquals(Tool.PEN, tool)

        hold(eraser = true)
        tools.leave()
        hold(eraser = true)
        assertEquals("it comes back with the button held", Tool.ERASER, tool)
        // Without an event in between.
        hold()
        assertEquals(Tool.PEN, tool)
    }

    // Press

    @Test
    fun `a press gives its tool for one gesture`() {
        pressMode()
        press(eraser = true)
        assertEquals(Tool.ERASER, tool)
        gesture { assertEquals(Tool.ERASER, tool) }
        assertEquals(Tool.PEN, tool)
        press(lasso = true)
        gesture { assertEquals(Tool.LASSO, tool) }
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a second press before acting cancels the first`() {
        pressMode()
        press(eraser = true)
        press(eraser = true)
        assertEquals(Tool.PEN, tool)
        press(eraser = true)
        assertEquals(Tool.ERASER, tool)
    }

    @Test
    fun `the other button replaces the tool`() {
        pressMode()
        press(eraser = true)
        press(lasso = true)
        assertEquals(Tool.LASSO, tool)
        press(lasso = true)
        assertEquals("canceled, not back to the first", Tool.PEN, tool)
    }

    @Test
    fun `a button kept down is one press`() {
        pressMode()
        hold(eraser = true)
        gesture { hold(eraser = true) }
        assertEquals(Tool.PEN, tool)
        gesture { assertEquals(Tool.PEN, tool) }
        tools.leave()
        hold(eraser = true)
        assertEquals("not a new press", Tool.PEN, tool)
    }

    @Test
    fun `a press during a gesture is for the next one`() {
        pressMode()
        gesture {
            press(eraser = true)
            assertEquals(Tool.PEN, tool)
        }
        assertEquals(Tool.ERASER, tool)
        gesture { press(eraser = true) }
        assertEquals("the first one was used", Tool.ERASER, tool)
        gesture {}
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `an interrupted gesture gives the press back`() {
        pressMode()
        press(lasso = true)
        tools.startGesture()
        tools.endGesture(isInterrupted = true)
        assertEquals(Tool.LASSO, tool)
        gesture {}
        assertEquals(Tool.PEN, tool)
    }

    @Test
    fun `a tool chosen in the toolbar replaces a press`() {
        pressMode()
        press(eraser = true)
        tools.choose(Tool.PEN)
        assertEquals(Tool.PEN, tool)

        press(eraser = true)
        tools.startGesture()
        tools.choose(Tool.HIGHLIGHTER)
        assertEquals("the gesture goes on", Tool.ERASER, tool)
        tools.endGesture(isInterrupted = true)
        assertEquals(Tool.HIGHLIGHTER, tool)
    }

    @Test
    fun `a press waits for a stylus that went away`() {
        pressMode()
        press(eraser = true)
        tools.leave()
        assertEquals(Tool.ERASER, tool)
        hold()
        assertEquals(Tool.ERASER, tool)
    }

    @Test
    fun `another mode forgets the press`() {
        pressMode()
        press(eraser = true)
        tools.mode = StylusButtonMode.HOLD
        assertEquals(Tool.PEN, tool)
        hold(eraser = true)
        assertEquals(Tool.ERASER, tool)
        pressMode()
        assertEquals("held is not pressed", Tool.PEN, tool)
    }

    // Selection

    @Test
    fun `the lasso stays while strokes are selected`() {
        hold(lasso = true)
        gesture { tools.hasSelection = true }
        assertFalse("the button gives the whole lasso", tools.isOnlyForSelection)
        hold()
        assertEquals(Tool.LASSO, tool)
        assertTrue(tools.isOnlyForSelection)
        tools.hasSelection = false
        assertEquals(Tool.PEN, tool)
        assertFalse(tools.isOnlyForSelection)
    }

    @Test
    fun `a button still works over a selection`() {
        tools.hasSelection = true
        hold(eraser = true)
        assertEquals(Tool.ERASER, tool)
        assertFalse(tools.isOnlyForSelection)
        hold()
        assertEquals(Tool.LASSO, tool)
    }

    @Test
    fun `the lasso of the toolbar is not only for the selection`() {
        tools.choose(Tool.LASSO)
        tools.hasSelection = true
        assertFalse(tools.isOnlyForSelection)
    }

    private fun pressMode() {
        tools.mode = StylusButtonMode.PRESS
    }

    private fun hold(eraser: Boolean = false, lasso: Boolean = false) =
        tools.updateButtons(eraser, lasso)

    private fun press(eraser: Boolean = false, lasso: Boolean = false) {
        hold(eraser, lasso)
        hold()
    }

    private fun gesture(during: () -> Unit) {
        tools.startGesture()
        during()
        tools.endGesture(isInterrupted = false)
    }
}
