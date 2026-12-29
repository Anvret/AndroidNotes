package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 10 px per mm at 100%, on a screen of 240 x 160 mm. */
class ViewportTest {
    private val viewport = viewport(List(9) { PageSize(210f, 297f) })

    @Test
    fun `a notebook opens on its first page, centered, at its real size`() {
        assertEquals(1.0, viewport.zoom, 0.0)
        assertEquals(10.0, viewport.pixelsPerMm, 0.0)
        assertEquals(150f, viewport.pageLeftPx(0), 0.01f)
        assertEquals(80f, viewport.pageTopPx(0), 0.01f)
        assertEquals(0, viewport.currentPage)
    }

    @Test
    fun `scrolling stops at both ends`() {
        viewport.scrollBy(0f, -500f)
        assertEquals(80f, viewport.pageTopPx(0), 0.01f)

        viewport.scrollBy(0f, 1e6f)
        assertEquals(1600f - 80f - 2970f, viewport.pageTopPx(8), 0.01f)
        assertEquals(0f, viewport.roomBelowPx, 0.01f)
    }

    @Test
    fun `pages that fit in the width do not move sideways`() {
        viewport.scrollBy(300f, 0f)

        assertEquals(150f, viewport.pageLeftPx(0), 0.01f)
        assertEquals(0f, viewport.roomLeftPx, 0f)
        assertEquals(0f, viewport.roomRightPx, 0f)
    }

    @Test
    fun `zoomed pages move sideways up to their gap`() {
        viewport.zoomBy(2f, 1200f, 0f)
        viewport.scrollBy(-1e6f, 0f)
        assertEquals(160f, viewport.pageLeftPx(0), 0.01f)

        viewport.scrollBy(1e6f, 0f)
        assertEquals(2400f - 160f, viewport.pageLeftPx(0) + 4200f, 0.01f)
    }

    @Test
    fun `the zoom keeps the point under the fingers`() {
        viewport.scrollBy(0f, 5000f)
        val index = viewport.pageAt(700f, 900f)
        val xMm = (700f - viewport.pageLeftPx(index)) / viewport.pixelsPerMm
        val yMm = (900f - viewport.pageTopPx(index)) / viewport.pixelsPerMm

        viewport.zoomBy(3f, 700f, 900f)

        assertEquals(3.0, viewport.zoom, 0.0)
        assertEquals(xMm, (700f - viewport.pageLeftPx(index)) / viewport.pixelsPerMm, 0.01)
        assertEquals(yMm, (900f - viewport.pageTopPx(index)) / viewport.pixelsPerMm, 0.01)
    }

    @Test
    fun `the zoom stays between 50 and 400 percent`() {
        viewport.zoomBy(100f, 0f, 0f)
        assertEquals(4.0, viewport.zoom, 0.0)

        viewport.zoomBy(0.001f, 0f, 0f)
        assertEquals(0.5, viewport.zoom, 0.0)
    }

    @Test
    fun `only the pages that touch the screen are visible`() {
        assertEquals(0..0, visiblePages())

        // The bottom of the screen is 1 px over the top of the second page, then 1 px under.
        viewport.scrollBy(0f, 3130f - 1600f - 1f)
        assertEquals(0..0, visiblePages())
        viewport.scrollBy(0f, 2f)
        assertEquals(0..1, visiblePages())
    }

    @Test
    fun `the current page is the one in the middle`() {
        // The second page starts 3130 px down: under the middle of the screen, then over it.
        viewport.scrollBy(0f, 3130f - 1000f)
        assertEquals(0, viewport.currentPage)
        viewport.scrollBy(0f, 400f)
        assertEquals(1, viewport.currentPage)
    }

    @Test
    fun `the last page is current at the end, even if it is short`() {
        val short = viewport(List(9) { PageSize(210f, 50f) })
        short.scrollBy(0f, 1e6f)
        assertEquals(8, short.currentPage)
    }

    @Test
    fun `a rotation keeps the top of the screen and the axis of the pages`() {
        viewport.scrollBy(0f, 5000f)
        val top = viewport.pageTopPx(2)

        viewport.resize(1600, 2400, 10.0)

        assertEquals(top, viewport.pageTopPx(2), 0.01f)
        assertEquals(800f - 1050f, viewport.pageLeftPx(2), 0.01f)
    }

    @Test
    fun `the pages can be pulled past their end, and zoomed there`() {
        viewport.scrollBy(0f, 1e6f)
        val top = viewport.pageTopPx(8)
        val yMm = (700f - top) / viewport.pixelsPerMm

        viewport.overscrollPx = 40f
        assertEquals(top - 40f, viewport.pageTopPx(8), 0.01f)
        assertEquals(0f, viewport.roomBelowPx, 0.01f)
        assertEquals(8, viewport.pageAt(1200f, 1600f - 80f - 41f))
        assertEquals(PageLayout.NO_PAGE, viewport.pageAt(1200f, 1600f - 80f - 39f))

        viewport.zoomBy(2f, 1200f, 660f)
        assertEquals(yMm, (660f - viewport.pageTopPx(8)) / viewport.pixelsPerMm, 0.01)
    }

    @Test
    fun `losing pages brings the screen back over those left`() {
        viewport.scrollBy(0f, 1e6f)
        viewport.layout = PageLayout(listOf(PageSize(210f, 297f)))
        assertEquals(0, viewport.lastVisiblePage)
        assertEquals(0f, viewport.roomBelowPx, 0.01f)
    }

    @Test
    fun `an empty notebook has no page to show`() {
        val empty = viewport(emptyList())
        empty.scrollBy(10f, 10f)
        assertTrue(empty.lastVisiblePage < empty.firstVisiblePage)
        assertEquals(PageLayout.NO_PAGE, empty.currentPage)
    }

    private fun visiblePages() = viewport.firstVisiblePage..viewport.lastVisiblePage

    private fun viewport(sizes: List<PageSize>) =
        Viewport().apply {
            resize(2400, 1600, 10.0)
            layout = PageLayout(sizes)
        }
}
