package com.anvret.androidnotes.model

import com.anvret.androidnotes.model.PageOrientation.LANDSCAPE
import com.anvret.androidnotes.model.PageOrientation.PORTRAIT
import org.junit.Assert.assertEquals
import org.junit.Test

class PageFormatTest {
    @Test
    fun `portrait sizes are the paper sizes in millimeters`() {
        assertEquals(PageSize(210f, 297f), PageFormat.A4.size(PORTRAIT))
        assertEquals(PageSize(148f, 210f), PageFormat.A5.size(PORTRAIT))
        assertEquals(PageSize(215.9f, 279.4f), PageFormat.LETTER.size(PORTRAIT))
    }

    @Test
    fun `landscape swaps width and height`() {
        assertEquals(PageSize(297f, 210f), PageFormat.A4.size(LANDSCAPE))
        assertEquals(PageSize(210f, 148f), PageFormat.A5.size(LANDSCAPE))
        assertEquals(PageSize(279.4f, 215.9f), PageFormat.LETTER.size(LANDSCAPE))
    }
}
