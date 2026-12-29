package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PageLayoutTest {
    private val a4 = PageFormat.A4.size(PageOrientation.PORTRAIT)
    private val a4Landscape = PageFormat.A4.size(PageOrientation.LANDSCAPE)
    private val a5 = PageFormat.A5.size(PageOrientation.PORTRAIT)
    private val layout = PageLayout(listOf(a4, a5, a4Landscape))

    @Test
    fun `pages follow each other with a gap, at their real size`() {
        assertEquals(8.0, layout.topMm(0), 0.0)
        assertEquals(8.0 + 297 + 8, layout.topMm(1), 0.0)
        assertEquals(8.0 + 297 + 8 + 210 + 8, layout.topMm(2), 0.0)
        assertEquals(8.0 + 297 + 8 + 210 + 8 + 210 + 8, layout.heightMm, 0.0)
    }

    @Test
    fun `pages of any width share the same axis`() {
        assertEquals(-105.0, layout.leftMm(0), 0.0)
        assertEquals(-74.0, layout.leftMm(1), 0.0)
        assertEquals(-148.5, layout.leftMm(2), 0.0)
        assertEquals(297.0 + 16, layout.widthMm, 0.0)
    }

    @Test
    fun `a point is on a page only inside its edges`() {
        assertEquals(0, layout.pageAt(0.0, 8.0))
        assertEquals(1, layout.pageAt(-74.0, 400.0))
        // In the gap, beside the narrow page, and below the last one.
        assertEquals(PageLayout.NO_PAGE, layout.pageAt(0.0, 306.0))
        assertEquals(PageLayout.NO_PAGE, layout.pageAt(-75.0, 400.0))
        assertEquals(PageLayout.NO_PAGE, layout.pageAt(0.0, layout.heightMm))
    }

    @Test
    fun `every page is found in a long notebook`() {
        val long = PageLayout(List(100) { PageSize(210f, 297f) })
        for (index in 0 until 100) {
            assertEquals(index, long.firstPageEndingBelow(long.topMm(index)))
            assertEquals(index + 1, long.firstPageEndingBelow(long.bottomMm(index)))
        }
    }

    @Test
    fun `a notebook without pages is empty`() {
        val empty = PageLayout(emptyList())
        assertEquals(0.0, empty.heightMm, 0.0)
        assertEquals(PageLayout.NO_PAGE, empty.pageAt(0.0, 0.0))
    }
}
