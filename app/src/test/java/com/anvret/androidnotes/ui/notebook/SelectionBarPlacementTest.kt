package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectionBarPlacementTest {
    private val area = IntSize(1000, 800)
    private val toolbar = Rect(200f, 10f, 800f, 70f)

    @Test
    fun `above the strokes, centered`() {
        assertEquals(Offset(470f, 240f), place(Rect(400f, 300f, 600f, 400f)))
    }

    @Test
    fun `below them when there is no room above, or when the toolbar is there`() {
        assertEquals(Offset(70f, 110f), place(Rect(50f, 40f, 150f, 100f)))
        assertEquals(Offset(470f, 170f), place(Rect(400f, 100f, 600f, 160f)))
    }

    @Test
    fun `inside the screen at every edge of the page`() {
        assertEquals("left", 10f, place(Rect(-50f, 300f, 20f, 400f))?.x)
        assertEquals("right", 930f, place(Rect(980f, 300f, 1_100f, 400f))?.x)
        assertEquals("bottom", 640f, place(Rect(400f, 700f, 600f, 900f))?.y)
    }

    @Test
    fun `over strokes larger than the screen, away from the toolbar`() {
        val huge = Rect(-500f, -500f, 2_000f, 2_000f)
        assertEquals(Offset(470f, 10f), place(huge, toolbar = null))
        assertEquals(Offset(470f, 740f), place(huge))
    }

    @Test
    fun `next to a toolbar that covers all the strokes`() {
        val low = IntSize(1000, 160)
        val place = selectionBarOffset(Rect(400f, 0f, 600f, 90f), low, BAR, MARGIN, toolbar)
        assertEquals(Offset(470f, 100f), place)
    }

    @Test
    fun `not over the handle that turns the strokes`() {
        val huge = Rect(-500f, -500f, 2_000f, 2_000f)
        val handle = Rect(490f, 20f, 510f, 40f)
        val place = selectionBarOffset(huge, area, BAR, MARGIN, toolbar = null, handle)
        assertEquals(Offset(470f, 740f), place)
        // No room anywhere else.
        val low = IntSize(1000, 80)
        val only = selectionBarOffset(huge, low, BAR, MARGIN, toolbar = null, handle)
        assertEquals(Offset(470f, 20f), only)
    }

    @Test
    fun `nowhere when the strokes are not on screen`() {
        assertNull(place(Rect(400f, -300f, 600f, -10f)))
    }

    private fun place(frame: Rect, toolbar: Rect? = this.toolbar) =
        selectionBarOffset(frame, area, BAR, MARGIN, toolbar)

    private companion object {
        val BAR = IntSize(60, 50)
        const val MARGIN = 10
    }
}
