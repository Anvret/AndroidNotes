package com.anvret.androidnotes.ui.theme

import androidx.compose.ui.graphics.luminance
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
}
