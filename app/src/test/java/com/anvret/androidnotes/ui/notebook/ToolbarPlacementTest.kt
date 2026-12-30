package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import com.anvret.androidnotes.model.ToolbarPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarPlacementTest {
    private val bounds =
        ToolbarBounds(areaWidth = 2000, areaHeight = 940, barWidth = 760, barHeight = 100, 20)
    private val saved = ToolbarPosition(0f, 0.5f)
    private val placement = ToolbarPlacement()

    private fun place() = placement.place(bounds, saved)

    @Test
    fun `the bar follows the drag and stays where it is dropped`() {
        assertEquals(IntOffset(20, 420), place())

        placement.startDrag()
        placement.dragBy(Offset(200f, 100f))
        placement.dragBy(Offset(100f, 100f))
        assertEquals(IntOffset(320, 620), place())

        // Before the saved position is read again.
        assertEquals(ToolbarPosition(0.25f, 0.75f), placement.drop(100f, 100f))
        assertEquals(IntOffset(320, 620), place())
    }

    @Test
    fun `a finger that went out of bounds finds the bar where it left it`() {
        place()
        placement.startDrag()
        placement.dragBy(Offset(-500f, 0f))
        assertEquals(IntOffset(20, 420), place())

        placement.dragBy(Offset(600f, 0f))
        assertEquals(IntOffset(120, 420), place())
    }

    @Test
    fun `a drop without a drag saves nothing`() {
        place()
        assertNull(placement.drop(100f, 100f))
    }

    @Test
    fun `only the bar covers the canvas, and only while it is shown`() {
        assertFalse(placement.covers(100f, 450f))

        place()
        assertTrue(placement.covers(100f, 450f))
        assertFalse(placement.covers(100f, 400f))
        assertFalse(placement.covers(780f, 450f))

        placement.remove()
        assertFalse(placement.covers(100f, 450f))
    }
}
