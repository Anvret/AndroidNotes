package com.anvret.androidnotes.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.anvret.androidnotes.model.PageTheme.DARK
import com.anvret.androidnotes.model.PageTheme.LIGHT
import com.anvret.androidnotes.ui.notebook.HsvColor
import com.anvret.androidnotes.ui.theme.appColorsFor
import com.anvret.androidnotes.ui.theme.shownPaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

class PageThemeTest {
    private val penColors = BrushSettings.defaultFor(StrokeTool.PEN).favoriteColors
    private val highlighterColors = BrushSettings.defaultFor(StrokeTool.HIGHLIGHTER).favoriteColors

    /** A bit of everything: each hue, pale or not, dark or not. */
    private val colors = buildList {
        for (hue in 0 until 360 step 15) {
            for (saturation in listOf(0f, 0.3f, 0.6f, 1f)) {
                for (value in listOf(0f, 0.2f, 0.5f, 0.8f, 1f)) {
                    add(HsvColor(hue.toFloat(), saturation, value).toArgb())
                }
            }
        }
    }

    @Test
    fun `the light theme shows the real colors`() {
        for (color in colors) assertEquals(color, LIGHT.shown(color))
    }

    @Test
    fun `black shows as white, and white as a dark gray`() {
        assertEquals(WHITE, DARK.shown(BLACK))
        assertEquals(0xFF141414.toInt(), DARK.shown(WHITE))
    }

    @Test
    fun `dark blue shows as light blue`() {
        val shown = HsvColor.of(DARK.shown(0xFF000080.toInt()))

        assertEquals(240f, shown.hue, 1f)
        assertEquals(1f, shown.value, 0.01f)
        assertTrue("$shown", shown.saturation in 0.3f..0.6f)
    }

    @Test
    fun `the hue never changes`() {
        for (color in colors) {
            val real = HsvColor.of(color)
            val shown = HsvColor.of(DARK.shown(color))
            // With so little color, rounding decides the hue.
            if (minOf(real.saturation * real.value, shown.saturation * shown.value) < 0.1f) continue
            val turn = (shown.hue - real.hue).mod(360f)
            assertTrue("${hex(color)}: $real, $shown", minOf(turn, 360 - turn) < 5f)
        }
    }

    @Test
    fun `the transparency does not change`() {
        assertEquals(0x80FFFFFF.toInt(), DARK.shown(0x80000000.toInt()))
        assertEquals(0x00141414, DARK.shown(0x00FFFFFF))
    }

    @Test
    fun `any ink is as readable as on light paper, up to a comfortable contrast`() {
        val lightPaper = appColorsFor(dark = false).shownPaper
        val darkPaper = appColorsFor(dark = true).shownPaper
        for (color in colors + penColors) {
            val real = contrast(Color(color), lightPaper)
            val shown = contrast(Color(DARK.shown(color)), darkPaper)
            // The paper is not exactly white, nor its dark version the darkest gray.
            assertTrue("${hex(color)}: $real, $shown", shown >= minOf(real, 4f) * 0.85f)
        }
    }

    @Test
    fun `pen ink stays readable under and over the highlighter`() {
        val paper = appColorsFor(dark = true).shownPaper
        val pen = Color(DARK.shown(penColors.first()))
        for (color in highlighterColors) {
            val highlighter = Color(DARK.shown(color)).copy(alpha = 0.5f)
            val highlighted = highlighter.compositeOver(paper)
            val dry = contrast(pen, highlighted)
            val wet = contrast(highlighter.compositeOver(pen), highlighted)
            assertTrue("${hex(color)}: dry $dry", dry >= 4.5f)
            assertTrue("${hex(color)}: wet $wet", wet >= 3f)
            assertTrue("${hex(color)} is seen", contrast(highlighted, paper) >= 1.2f)
        }
    }

    private fun hex(color: Int) = "#%08X".format(color)

    /** Contrast ratio of WCAG 2. */
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
