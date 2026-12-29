package com.anvret.androidnotes.ui.notebook

import org.junit.Assert.assertEquals
import org.junit.Test

class HsvColorTest {
    private fun hex(color: HsvColor) = "%08X".format(color.toArgb())

    @Test
    fun `the hue turns from red to green to blue`() {
        assertEquals("FFFF0000", hex(HsvColor(0f, 1f, 1f)))
        assertEquals("FFFFFF00", hex(HsvColor(60f, 1f, 1f)))
        assertEquals("FF00FF00", hex(HsvColor(120f, 1f, 1f)))
        assertEquals("FF0000FF", hex(HsvColor(240f, 1f, 1f)))
        assertEquals("FFFF0000", hex(HsvColor(360f, 1f, 1f)))
    }

    @Test
    fun `saturation goes from white, value from black`() {
        assertEquals("FFFFFFFF", hex(HsvColor(200f, 0f, 1f)))
        assertEquals("FF000000", hex(HsvColor(200f, 1f, 0f)))
        assertEquals("FF804040", hex(HsvColor(0f, 0.5f, 128 / 255f)))
    }

    @Test
    fun `a color that is not changed stays exactly the same`() {
        for (red in 0..255 step 15) {
            for (green in 0..255 step 15) {
                for (blue in 0..255 step 5) {
                    val argb = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
                    assertEquals(argb, HsvColor.of(argb).toArgb())
                }
            }
        }
    }

    @Test
    fun `the color under the finger is the one shown there`() {
        val start = HsvColor(0f, 0f, 0.7f)

        // Straight down is a quarter of a turn, half way to the edge.
        val picked = start.pickedAt(0f, 50f, 100f)
        assertEquals(90f, picked.hue, 0.01f)
        assertEquals(0.5f, picked.saturation, 0.001f)
        assertEquals(0.7f, picked.value, 0f)

        val up = start.pickedAt(-30f, -40f, 100f)
        assertEquals(-30f, up.wheelX(100f), 0.01f)
        assertEquals(-40f, up.wheelY(100f), 0.01f)
    }

    @Test
    fun `outside the wheel the edge is picked`() {
        val picked = HsvColor(0f, 0f, 1f).pickedAt(-500f, 0f, 100f)

        assertEquals(180f, picked.hue, 0.01f)
        assertEquals(1f, picked.saturation, 0f)
    }
}
