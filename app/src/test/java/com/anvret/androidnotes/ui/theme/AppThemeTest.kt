package com.anvret.androidnotes.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppThemeTest {
    @Test
    fun `light mode shows dark text on a light background`() {
        val colors = colorSchemeFor(dark = false)

        assertTrue(colors.background.luminance() > 0.5f)
        assertTrue(colors.onBackground.luminance() < 0.5f)
    }

    @Test
    fun `dark mode shows light text on a dark background`() {
        val colors = colorSchemeFor(dark = true)

        assertTrue(colors.background.luminance() < 0.5f)
        assertTrue(colors.onBackground.luminance() > 0.5f)
    }

    @Test
    fun `the window shown at launch has the color of the light background`() {
        assertEquals(colorSchemeFor(dark = false).background, windowBackground("values"))
    }

    @Test
    fun `the window shown at launch has the color of the dark background`() {
        assertEquals(colorSchemeFor(dark = true).background, windowBackground("values-night"))
    }

    @Test
    fun `text is readable on its background in light mode`() = assertReadable(dark = false)

    @Test
    fun `text is readable on its background in dark mode`() = assertReadable(dark = true)

    private fun windowBackground(folder: String): Color {
        val xml = File("src/main/res/$folder/themes.xml").readText()
        val argb = Regex("windowBackground\">#([0-9A-F]{8})<").find(xml)!!.groupValues[1]
        return Color(argb.toLong(radix = 16))
    }

    private fun assertReadable(dark: Boolean) {
        val scheme = colorSchemeFor(dark)
        val app = appColorsFor(dark)
        val pairs =
            mapOf(
                "surface" to (scheme.onSurface to scheme.surface),
                "secondary text" to (scheme.onSurfaceVariant to scheme.surface),
                "sidebar" to (scheme.onSurfaceVariant to app.sidebar),
                "menu" to (scheme.onSurface to scheme.surfaceContainer),
                "primary" to (scheme.onPrimary to scheme.primary),
                "primary container" to (scheme.onPrimaryContainer to scheme.primaryContainer),
                "error" to (scheme.onError to scheme.error),
                "editor bar" to (app.onEditor to app.editorBar),
                "editor tab" to (app.onEditor to app.editorTab),
            )
        pairs.forEach { (name, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$name: contrast $ratio is under 4.5", ratio >= 4.5f)
        }
    }

    /** Contrast ratio of WCAG 2. Normal text needs 4.5. */
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}
