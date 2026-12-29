package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundPatternTest {
    private val a4 = PageFormat.A4.size(PageOrientation.PORTRAIT)

    @Test fun `a blank page has no pattern`() = assertPattern(PageBackground.BLANK, 0, 0)

    @Test
    fun `lines are 8 mm apart`() {
        assertPattern(PageBackground.LINED, rows = 37, columns = 0)
        assertEquals(8f, BackgroundPattern(PageBackground.LINED, a4).spacingMm, 0f)
    }

    @Test
    fun `the grid is 5 mm wide, without a line on the edge`() {
        // 210 mm is 42 squares, so 41 lines between them.
        assertPattern(PageBackground.GRID, rows = 59, columns = 41)
        assertEquals(5f, BackgroundPattern(PageBackground.GRID, a4).spacingMm, 0f)
    }

    @Test
    fun `dots are where the grid lines cross`() =
        assertPattern(PageBackground.DOTTED, rows = 59, columns = 41)

    private fun assertPattern(background: PageBackground, rows: Int, columns: Int) {
        val pattern = BackgroundPattern(background, a4)
        assertEquals(rows, pattern.rows)
        assertEquals(columns, pattern.columns)
    }
}
