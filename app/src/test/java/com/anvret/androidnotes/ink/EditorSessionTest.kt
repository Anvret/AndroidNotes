package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionTest {
    // One A4 page and its gap are 305 mm, the screen is 160 mm high.
    private val session =
        EditorSession().apply {
            viewport.resize(2400, 1600, 10.0)
            setPages(testPages(100))
        }

    @Test
    fun `the first pages are loaded when the notebook opens`() {
        assertEquals(0..2, session.loadedPages)
        assertEquals(0, session.currentPage.value)
    }

    @Test
    fun `two pages are loaded on each side of the screen`() {
        scrollTo(page = 50)
        assertEquals(48..52, session.loadedPages)
        assertEquals(50, session.currentPage.value)

        scrollTo(page = 99)
        assertEquals(97..99, session.loadedPages)
    }

    @Test
    fun `scrolling inside a page loads nothing`() {
        val before = session.loadedPages
        session.viewport.scrollBy(0f, 100f)
        session.onViewportChanged()
        assertSame(before, session.loadedPages)
    }

    @Test
    fun `deleted pages are not loaded any more`() {
        scrollTo(page = 99)
        var notified = 0
        session.onPagesChanged = { notified++ }

        session.setPages(session.pages.take(2))

        assertEquals(1, notified)
        assertEquals(0..1, session.loadedPages)
        assertEquals(1, session.currentPage.value)
    }

    @Test
    fun `a notebook without pages loads nothing`() {
        session.setPages(emptyList())
        assertTrue(session.loadedPages.isEmpty())
        assertEquals(PageLayout.NO_PAGE, session.currentPage.value)
    }

    /** Puts the top of a page 10 mm above the top of the screen. */
    private fun scrollTo(page: Int) {
        session.viewport.scrollBy(0f, session.viewport.pageTopPx(page) + 100f)
        session.onViewportChanged()
    }
}
