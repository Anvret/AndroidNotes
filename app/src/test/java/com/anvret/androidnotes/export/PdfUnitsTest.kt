package com.anvret.androidnotes.export

import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfUnitsTest {
    @Test
    fun `pages have their usual size in points`() {
        assertEquals(595 to 842, points(PageFormat.A4, PageOrientation.PORTRAIT))
        assertEquals(842 to 595, points(PageFormat.A4, PageOrientation.LANDSCAPE))
        assertEquals(420 to 595, points(PageFormat.A5, PageOrientation.PORTRAIT))
        assertEquals(612 to 792, points(PageFormat.LETTER, PageOrientation.PORTRAIT))
    }

    private fun points(format: PageFormat, orientation: PageOrientation) =
        format.size(orientation).let { wholePoints(it.widthMm) to wholePoints(it.heightMm) }
}
