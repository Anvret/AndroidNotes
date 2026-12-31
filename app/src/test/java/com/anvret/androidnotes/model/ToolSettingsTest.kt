package com.anvret.androidnotes.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSettingsTest {
    @Test
    fun `there is a valid default for every favorite the settings can show`() {
        for (tool in StrokeTool.entries) {
            val brush = BrushSettings.defaultFor(tool)
            val range = BrushSettings.widthRange(tool)

            assertEquals(AppSettings.FAVORITE_COUNTS.last, brush.favoriteColors.distinct().size)
            assertEquals(AppSettings.FAVORITE_COUNTS.last, brush.favoriteWidths.distinct().size)
            assertTrue(brush.favoriteColors.all { it ushr 24 == 0xFF })
            assertTrue(brush.favoriteWidths.all { it in range })
        }
    }

    @Test
    fun `every percentage the slider can show survives being saved`() {
        for (percent in BrushSettings.OPACITY_PERCENTS) {
            val opacity = BrushSettings.opacityOf(percent)
            assertTrue(opacity in 1 until Stroke.MAX_OPACITY)
            assertEquals(percent, BrushSettings.percentOf(opacity))
        }
        assertNull("always opaque", BrushSettings.defaultFor(StrokeTool.PEN).opacity)
    }

    @Test
    fun `an edited favorite is selected, and the other tool does not change`() {
        val before = ToolSettings()
        val after = before.withBrush(StrokeTool.PEN) { it.withFavoriteColor(2, -1) }

        assertEquals(-1, after.pen.color)
        assertEquals(
            before.pen.favoriteColors.toMutableList().also { it[2] = -1 },
            after.pen.favoriteColors,
        )
        assertEquals(before.highlighter, after.highlighter)
    }
}
