package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.Page
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PageReorderTest {
    private val pages = testPages(5)

    @Test
    fun `a page goes to an index in both directions`() {
        assertOrder(pages.withPageAt(pages[1].id, 3), 0, 2, 3, 1, 4)
        assertOrder(pages.withPageAt(pages[3].id, 0), 3, 0, 1, 2, 4)
    }

    @Test
    fun `an index past the end is the end, for a list that got shorter`() {
        assertOrder(pages.withPageAt(pages[0].id, 9), 1, 2, 3, 4, 0)
    }

    @Test
    fun `a page goes after another in both directions, or to the start`() {
        assertOrder(pages.withPageAfter(pages[0].id, pages[3].id), 1, 2, 3, 0, 4)
        assertOrder(pages.withPageAfter(pages[4].id, pages[1].id), 0, 1, 4, 2, 3)
        assertOrder(pages.withPageAfter(pages[2].id, null), 2, 0, 1, 3, 4)
    }

    @Test
    fun `the list is the same when nothing moves`() {
        assertSame(pages, pages.withPageAt(pages[2].id, 2))
        assertSame(pages, pages.withPageAfter(pages[2].id, pages[1].id))
        assertSame(pages, pages.withPageAfter(pages[0].id, null))
        assertSame(pages, pages.withPageAfter(pages[2].id, pages[2].id))
    }

    @Test
    fun `a page deleted in the meantime moves nothing`() {
        val gone = UUID.randomUUID()
        assertSame(pages, pages.withPageAt(gone, 2))
        assertSame(pages, pages.withPageAfter(gone, pages[1].id))
        assertSame(pages, pages.withPageAfter(pages[1].id, gone))
        assertSame(emptyList<Page>(), emptyList<Page>().withPageAt(gone, 0))
    }

    @Test
    fun `the page before is the one to move after`() {
        val moved = pages.withPageAt(pages[0].id, 2)
        assertEquals(pages[2].id, moved.pageBefore(pages[0].id))
        assertEquals(moved, pages.withPageAfter(pages[0].id, pages[2].id))
        assertNull(pages.pageBefore(pages[0].id))
    }

    @Test
    fun `a thumbnail takes the cell it covers most`() {
        // Cells of 100 x 200 with gaps of 10. The first row is above the screen.
        val cells = PageCells(columns = 2, left = 0f, top = -210f, stepX = 110f, stepY = 210f)
        assertEquals(2, cells.nearest(0f, 0f, count = 9))
        assertEquals(2, cells.nearest(54f, 104f, count = 9))
        assertEquals(3, cells.nearest(56f, 104f, count = 9))
        assertEquals(4, cells.nearest(54f, 106f, count = 9))
    }

    @Test
    fun `a thumbnail outside the cells takes the closest one`() {
        val cells = PageCells(columns = 2, left = 0f, top = 0f, stepX = 110f, stepY = 210f)
        assertEquals(0, cells.nearest(-500f, -500f, count = 5))
        assertEquals(1, cells.nearest(500f, -500f, count = 5))
        // There is no page beside the last one.
        assertEquals(4, cells.nearest(110f, 420f, count = 5))
        assertEquals(4, cells.nearest(0f, 5000f, count = 5))
    }

    @Test
    fun `a cell is found from its own corner`() {
        val cells = PageCells(columns = 2, left = 5f, top = -30f, stepX = 110f, stepY = 210f)
        for (index in 0 until 9) {
            assertEquals(index, cells.nearest(cells.leftOf(index), cells.topOf(index), count = 9))
        }
    }

    @Test
    fun `the view scrolls faster closer to its edges, and not in the middle`() {
        fun speedAt(y: Float) = autoScrollSpeed(y, start = -20f, end = 980f, zone = 100f)
        assertEquals(0f, speedAt(80f), 0f)
        assertEquals(0f, speedAt(880f), 0f)
        assertEquals(-0.5f, speedAt(30f), 0.001f)
        assertEquals(0.5f, speedAt(930f), 0.001f)
        assertEquals(-1f, speedAt(-500f), 0f)
        assertEquals(1f, speedAt(5000f), 0f)
    }

    @Test
    fun `a view smaller than its two zones still has a middle`() {
        assertEquals(0f, autoScrollSpeed(50f, start = 0f, end = 100f, zone = 300f), 0f)
        assertEquals(0f, autoScrollSpeed(0f, start = 0f, end = 0f, zone = 300f), 0f)
    }

    private fun assertOrder(actual: List<Page>, vararg expected: Int) =
        assertEquals(expected.map { pages[it] }, actual)
}
