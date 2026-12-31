package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPlacementTest {
    @Test
    fun `a panel covers its place on the canvas until it is gone`() {
        val placement = PanelPlacement()
        placement.canvasOffset = Offset(0f, 50f)
        placement.place("bar", Rect(100f, 850f, 500f, 950f))
        placement.place("import", Rect(200f, 970f, 400f, 1_050f))
        assertTrue(placement.covers(100f, 800f))
        assertTrue(placement.covers(300f, 950f))
        assertFalse("between them", placement.covers(300f, 910f))
        assertFalse(placement.covers(300f, 790f))

        placement.place("bar", Rect(100f, 250f, 500f, 350f))
        assertFalse("it moved", placement.covers(100f, 800f))
        placement.remove("bar")
        assertFalse(placement.covers(100f, 200f))
        assertTrue(placement.covers(300f, 950f))
    }
}
