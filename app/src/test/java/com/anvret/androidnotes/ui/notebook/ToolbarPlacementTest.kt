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
    fun `a bar that grows keeps its left edge, or as close as the window allows`() {
        val right = ToolbarPosition(1f, 0f)
        assertEquals(IntOffset(1220, 20), placement.place(bounds, right))

        assertEquals(IntOffset(980, 20), placement.place(bounds.copy(barWidth = 1000), right))
        // The same place again, whatever makes the layout run.
        assertEquals(IntOffset(980, 20), placement.place(bounds.copy(barWidth = 1000), right))
    }

    @Test
    fun `a bar that moved to fit stays under the finger when it shrinks`() {
        val right = ToolbarPosition(1f, 0f)
        placement.place(bounds, right)
        placement.place(bounds.copy(barWidth = 1000), right)

        assertEquals(IntOffset(980, 20), placement.place(bounds, right))
        assertTrue(placement.covers(1000f, 50f))
    }

    @Test
    fun `a bar that changed its size can be dropped elsewhere, then follows a rotation`() {
        place()
        val narrow = bounds.copy(barWidth = 560)
        placement.place(narrow, saved)
        placement.startDrag()
        placement.dragBy(Offset(700f, 0f))
        placement.drop(100f, 100f)

        assertEquals(IntOffset(720, 420), placement.place(narrow, saved))
        val rotated = narrow.copy(areaWidth = 940, areaHeight = 2000)
        assertEquals(IntOffset(190, 950), placement.place(rotated, saved))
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
