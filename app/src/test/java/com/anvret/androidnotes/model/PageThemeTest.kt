package com.anvret.androidnotes.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.model.PageTheme.DARK
import com.anvret.androidnotes.model.PageTheme.LIGHT
import com.anvret.androidnotes.ui.notebook.HsvColor
import com.anvret.androidnotes.ui.theme.appColorsFor
import com.anvret.androidnotes.ui.theme.shownPaper
import kotlin.math.abs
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
    fun `ink has its real color without a theme, as in a PDF`() {
        for (color in colors) {
            assertEquals(color, drawnColor(StrokeTool.PEN, color, opacity = null))
            val transparent = (color and 0xFFFFFF) or (0x80 shl 24)
            assertEquals(transparent, drawnColor(StrokeTool.HIGHLIGHTER, color, opacity = null))
        }
    }

    @Test
    fun `only the transparency follows the opacity of a highlighter, in both themes`() {
        for (theme in PageTheme.entries) {
            for (color in highlighterColors) {
                val shown = theme.shown(StrokeTool.HIGHLIGHTER, color) and 0xFFFFFF
                for (opacity in listOf(0, 51, 128, 204, 255)) {
                    val drawn = drawnColor(StrokeTool.HIGHLIGHTER, color, opacity, theme)
                    assertEquals(opacity, drawn ushr 24)
                    assertEquals(shown, drawn and 0xFFFFFF)
                }
            }
        }
    }

    @Test
    fun `the pen stays opaque even if a file gives it an opacity`() {
        assertEquals(BLACK, drawnColor(StrokeTool.PEN, BLACK, opacity = 10))
    }

    @Test
    fun `a new highlighter has the look of the strokes without an opacity`() {
        val opacity = BrushSettings.defaultFor(StrokeTool.HIGHLIGHTER).opacity
        assertEquals(128, opacity)
        for (theme in PageTheme.entries) {
            for (color in highlighterColors) {
                assertEquals(
                    drawnColor(StrokeTool.HIGHLIGHTER, color, opacity = null, theme),
                    drawnColor(StrokeTool.HIGHLIGHTER, color, opacity, theme),
                )
            }
        }
    }

    @Test
    fun `the lightest highlighter is seen on the paper, and the pen is seen under the strongest`() {
        val percents = BrushSettings.OPACITY_PERCENTS
        for (theme in PageTheme.entries) {
            val paper = appColorsFor(dark = theme == DARK).shownPaper
            for (color in highlighterColors) {
                fun over(percent: Int, below: Color): Color {
                    val opacity = BrushSettings.opacityOf(percent)
                    return Color(drawnColor(StrokeTool.HIGHLIGHTER, color, opacity, theme))
                        .compositeOver(below)
                }
                // In levels of 255, on the channel where it shows most.
                val lightest = over(percents.first, paper)
                val difference =
                    255 *
                        maxOf(
                            abs(lightest.red - paper.red),
                            abs(lightest.green - paper.green),
                            abs(lightest.blue - paper.blue),
                        )
                assertTrue("$theme ${hex(color)}: $difference", difference >= 14f)

                val pen = Color(theme.shown(StrokeTool.PEN, penColors.first()))
                val wet = contrast(over(percents.last, pen), over(percents.last, paper))
                assertTrue("$theme ${hex(color)}: $wet", wet >= 1.2f)
            }
        }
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

    /**
     * As on light paper, or at least 2.6: the darkest pen color, red, only has 3.6 on the bare dark
     * page. For an instant, before it is dry, the highlighter is over the pen.
     */
    @Test
    fun `every pen color stays readable under and over every highlighter`() {
        for (highlighter in highlighterColors) {
            for (pen in penColors) {
                val (realDry, realWet) = contrastsOnHighlighter(LIGHT, pen, highlighter)
                val (dry, wet) = contrastsOnHighlighter(DARK, pen, highlighter)
                val name = "${hex(pen)} on ${hex(highlighter)}"
                assertTrue("$name: dry $realDry, $dry", dry >= minOf(realDry, 2.6f))
                assertTrue("$name: wet $realWet, $wet", wet >= minOf(realWet, 1.5f))
            }
        }
    }

    @Test
    fun `any highlighter is seen on the dark paper and lets the pen be read`() {
        val paper = appColorsFor(dark = true).shownPaper
        for (color in colors + highlighterColors) {
            val visible = contrast(highlighted(DARK, color), paper)
            // A vivid one, like pure blue, is also seen by its hue.
            val enough = if (color in highlighterColors) 1.3f else 1.15f
            assertTrue("${hex(color)} on the paper: $visible", visible >= enough)
            val (dry, _) = contrastsOnHighlighter(DARK, penColors.first(), color)
            assertTrue("black pen on ${hex(color)}: $dry", dry >= 7f)
        }
    }

    @Test
    fun `the default highlighters keep their hue`() {
        for (color in highlighterColors) {
            val shown = HsvColor.of(DARK.shown(StrokeTool.HIGHLIGHTER, color))
            assertEquals(hex(color), HsvColor.of(color).hue, shown.hue, 3f)
            assertTrue("${hex(color)}: $shown", shown.saturation > 0.5f)
        }
    }

    private fun shownHighlighter(theme: PageTheme, color: Int) =
        Color(theme.shown(StrokeTool.HIGHLIGHTER, color)).copy(alpha = 0.5f)

    private fun highlighted(theme: PageTheme, color: Int): Color =
        shownHighlighter(theme, color).compositeOver(appColorsFor(dark = theme == DARK).shownPaper)

    /** With the pen over the highlighter (dry), then under it (wet). */
    private fun contrastsOnHighlighter(theme: PageTheme, pen: Int, color: Int): Pair<Float, Float> {
        val ink = Color(theme.shown(StrokeTool.PEN, pen))
        val paper = highlighted(theme, color)
        val covered = shownHighlighter(theme, color).compositeOver(ink)
        return contrast(ink, paper) to contrast(covered, paper)
    }

    private fun hex(color: Int) = "#%08X".format(color)

    /** Contrast ratio of WCAG 2. */
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
