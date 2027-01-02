package com.anvret.androidnotes.model

import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.model.PageOrientation.LANDSCAPE
import com.anvret.androidnotes.model.PageOrientation.PORTRAIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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

class PageTest {
    @Test
    fun `an imported page has its own size, which no format gives`() {
        val size = PageSize(100f, 50f)
        val page = PAGE.copy(format = PageFormat.CUSTOM, size = size)

        assertEquals(size, page.size)
        assertEquals(listOf(PageFormat.A4, PageFormat.A5, PageFormat.LETTER), PageFormat.PRESETS)
        assertThrows(IllegalArgumentException::class.java) { PageFormat.CUSTOM.size(PORTRAIT) }
        assertThrows(IllegalArgumentException::class.java) { page.withFormat(PageFormat.CUSTOM) }
    }

    @Test
    fun `a source has a page number only if it is a PDF`() {
        val hash = AssetHash("0".repeat(64))

        assertThrows(IllegalArgumentException::class.java) { PageSource(hash, PageSourceKind.PDF) }
        assertThrows(IllegalArgumentException::class.java) {
            PageSource(hash, PageSourceKind.IMAGE, pageIndex = 0)
        }
    }
}
