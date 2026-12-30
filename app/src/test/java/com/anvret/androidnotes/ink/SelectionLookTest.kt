package com.anvret.androidnotes.ink

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.ui.theme.appColorsFor
import com.anvret.androidnotes.ui.theme.shownPaper
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is drawn over the pages. Marks need a contrast of 3 (WCAG 2). */
class SelectionLookTest {
    private val themes =
        mapOf(
            PageTheme.LIGHT to appColorsFor(dark = false),
            PageTheme.DARK to appColorsFor(dark = true),
        )

    @Test
    fun `the frame, the loop and the eraser are seen on the paper and around it`() {
        for ((theme, colors) in themes) {
            for (behind in listOf(colors.shownPaper, colors.canvas)) {
                val frame = contrast(Color(selectionColor(theme)), behind)
                assertTrue("$theme: frame $frame", frame >= 3f)
                val eraser = contrast(Color(CURSOR_COLOR), behind)
                assertTrue("$theme: eraser $eraser", eraser >= 3f)
            }
        }
    }

    @Test
    fun `the selected strokes stay readable under their tint`() {
        for ((theme, colors) in themes) {
            for (color in BrushSettings.defaultFor(StrokeTool.PEN).favoriteColors) {
                val ratio = contrast(tinted(theme, color), colors.shownPaper)
                val alone = contrast(Color(theme.shown(StrokeTool.PEN, color)), colors.shownPaper)
                val name = "$theme: #%08X".format(color)
                assertTrue("$name $ratio", ratio >= minOf(alone, 3f))
            }
        }
    }

    private fun tinted(theme: PageTheme, color: Int) =
        Color(selectionColor(theme))
            .copy(alpha = MARK_ALPHA / 255f)
            .compositeOver(Color(theme.shown(StrokeTool.PEN, color)))

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
