package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import com.anvret.androidnotes.model.ToolbarPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ToolbarBoundsTest {
    /** The bar moves by 1200 px to the right and 800 px down. Its default place is (620, 20). */
    private val bounds =
        ToolbarBounds(areaWidth = 2000, areaHeight = 940, barWidth = 760, barHeight = 100, 20)

    private fun drop(x: Float, y: Float, pxPerCmX: Float = 100f, pxPerCmY: Float = 100f) =
        bounds.positionOf(Offset(x, y), pxPerCmX, pxPerCmY)

    @Test
    fun `the default place is the top center`() {
        assertEquals(Offset(620f, 20f), bounds.offsetOf(ToolbarPosition.DEFAULT))
    }

    @Test
    fun `a dropped bar is found again at the same place`() {
        assertEquals(ToolbarPosition(0.25f, 0.75f), drop(320f, 620f))
        assertEquals(Offset(320f, 620f), bounds.offsetOf(ToolbarPosition(0.25f, 0.75f)))
    }

    @Test
    fun `the bar cannot leave the window`() {
        assertEquals(Offset(20f, 20f), bounds.clamp(Offset(-500f, -500f)))
        assertEquals(Offset(1220f, 820f), bounds.clamp(Offset(9000f, 9000f)))
        assertEquals(ToolbarPosition(1f, 1f), drop(9000f, 9000f))
    }

    @Test
    fun `dropped within 1 cm of the default place, the bar goes back there`() {
        assertEquals(ToolbarPosition.DEFAULT, drop(620f + 60f, 20f + 79f))
        assertNotEquals(ToolbarPosition.DEFAULT, drop(620f + 60f, 20f + 81f))
    }

    @Test
    fun `the centimeter follows the density of the screen in each direction`() {
        assertEquals(ToolbarPosition.DEFAULT, drop(620f + 150f, 20f, pxPerCmX = 200f))
        assertNotEquals(ToolbarPosition.DEFAULT, drop(620f, 20f + 150f, pxPerCmX = 200f))
    }

    @Test
    fun `after a rotation the bar keeps its share of the window`() {
        val rotated = bounds.copy(areaWidth = 940, areaHeight = 2000)

        assertEquals(Offset(160f, 1880f), rotated.offsetOf(ToolbarPosition(1f, 1f)))
        assertEquals(Offset(90f, 20f), rotated.offsetOf(ToolbarPosition.DEFAULT))
    }

    @Test
    fun `a bar as large as the window stays at its edge`() {
        val narrow = bounds.copy(areaWidth = 800)

        assertEquals(Offset(20f, 420f), narrow.offsetOf(ToolbarPosition(1f, 0.5f)))
        assertEquals(
            ToolbarPosition(0.5f, 0.5f),
            narrow.positionOf(Offset(300f, 420f), 100f, 100f),
        )
    }
}
