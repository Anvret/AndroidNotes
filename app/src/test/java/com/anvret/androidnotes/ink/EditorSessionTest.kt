package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionTest {
    // One A4 page and its gap are 305 mm, the screen is 160 mm high.
    private val session =
        testSession().apply {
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
    fun `the page being read stays in place when pages change around it`() {
        scrollTo(page = 50)
        val top = session.viewport.pageTopPx(50)
        val pages = session.pages

        session.setPages(testPages(2) + pages)
        assertEquals(52, session.currentPage.value)
        assertEquals(top, session.viewport.pageTopPx(52), 0.01f)
        assertEquals(50..54, session.loadedPages)

        session.setPages(pages.drop(10))
        assertEquals(40, session.currentPage.value)
        assertEquals(top, session.viewport.pageTopPx(40), 0.01f)
    }

    @Test
    fun `pages changed by a merge wait for the end of the touch`() {
        val before = session.pages
        val inserted = before[0].copy(id = UUID.randomUUID(), orderKey = keyBefore(before[1]))
        val resized = before[2].withFormat(PageFormat.A5).copy(updatedAt = 9)
        for (page in listOf(inserted, resized)) session.ink.expectPage(page)
        var updates = 0
        session.onPagesUpdated = { updates++ }
        session.ink.touches.start()

        val merged = before.take(1) + inserted + before[1] + resized + before.drop(3)
        session.updatePages(merged)
        assertSame(before, session.pages)
        assertEquals(0, updates)

        session.ink.touches.end()
        assertEquals(merged, session.pages)
        assertEquals(1, updates)

        // They are pages like the others from now on: undone and redone under a finger, say.
        session.updatePages(before)
        session.ink.touches.start()
        session.updatePages(merged)
        assertEquals(merged, session.pages)
    }

    @Test
    fun `what the user does during a touch shows at once, without the merge`() {
        val before = session.pages
        val moved = before[0].copy(orderKey = keyBefore(before[9]), updatedAt = 9)
        session.ink.expectPage(moved)
        session.ink.touches.start()
        val merged = before.subList(1, 9) + moved + before.drop(9)
        session.updatePages(merged)
        val added = before[0].copy(id = UUID.randomUUID(), orderKey = keyBefore(before[1]))

        session.updatePages(listOf(added) + merged)
        assertEquals(listOf(before[0], added) + before.drop(1), session.pages)
        // The user changes the merged page itself.
        val mine = moved.copy(updatedAt = 10)
        val latest = listOf(added) + before.subList(1, 9) + mine + before.drop(9)
        session.updatePages(latest)
        assertEquals(latest, session.pages)

        session.ink.touches.end()
        assertEquals(latest, session.pages)
    }

    @Test
    fun `a closed notebook does not follow the merge any more`() {
        val before = session.pages
        val added = before[0].copy(id = UUID.randomUUID())
        session.ink.expectPage(added)
        session.ink.touches.start()
        session.updatePages(listOf(added) + before)

        session.ink.close()

        assertSame(before, session.pages)
        assertNull(session.ink.pageInk(added.id))
    }

    @Test
    fun `the next page takes the place of the deleted one`() {
        scrollTo(page = 50)
        val top = session.viewport.pageTopPx(50)
        val next = session.pages[51]

        session.setPages(session.pages - session.pages[50])

        assertEquals(next, session.pages[session.currentPage.value])
        assertEquals(top, session.viewport.pageTopPx(50), 0.01f)
    }

    @Test
    fun `a page to show is scrolled to at once, or when it arrives`() {
        var notified = 0
        var shown = 0
        session.onPagesChanged = { notified++ }
        session.onPageShown = { shown++ }

        session.showPage(session.pages[30].id)
        assertEquals(1, notified)
        assertEquals(1, shown)
        assertEquals(30, session.currentPage.value)
        assertEquals(28..32, session.loadedPages)
        assertEquals(80f, session.viewport.pageTopPx(30), 0.01f)

        val added = testPages(1).single()
        session.showPage(added.id)
        assertEquals(30, session.currentPage.value)
        assertEquals(1, shown)
        session.setPages(session.pages.take(50) + added + session.pages.drop(50))
        assertEquals(50, session.currentPage.value)
        assertEquals(2, shown)
    }

    @Test
    fun `a shown page does not hold the scroll afterwards`() {
        session.showPage(session.pages[30].id)
        scrollTo(page = 60)
        session.setPages(session.pages.dropLast(1))
        assertEquals(60, session.currentPage.value)
    }

    @Test
    fun `a page to reveal is scrolled to only if it is off screen`() {
        scrollTo(page = 50)
        val top = session.viewport.pageTopPx(50)
        session.revealPage(session.pages[50].id)
        assertEquals(top, session.viewport.pageTopPx(50), 0.01f)

        session.revealPage(session.pages[70].id)
        assertEquals(70, session.currentPage.value)
        session.revealPage(session.pages[50].id)
        assertEquals(50, session.currentPage.value)
    }

    @Test
    fun `a page to reveal is looked for at its new place`() {
        val pages = session.pages
        val moved = pages[0].copy(updatedAt = 5)

        session.revealPage(moved.id, updatedAt = 5)
        // An older list, still without the move.
        session.setPages(pages.dropLast(1))
        assertEquals(0, session.currentPage.value)
        // Another page is read when the move arrives.
        scrollTo(page = 10)
        session.setPages(pages.subList(1, 40) + moved + pages.drop(40))

        assertEquals(39, session.currentPage.value)
        assertEquals(moved, session.pages[39])
    }

    @Test
    fun `the place and the zoom are those of the last view when another one replaces it`() {
        val session = testSession()
        session.setPages(testPages(20))
        val viewport = session.viewport
        viewport.resize(1600, 2560, 10.0)
        viewport.zoomBy(1.5f, 300f, 400f)
        viewport.scrollBy(70f, 9_000f)
        session.onViewportChanged()
        val place = place(viewport)

        // Back from another screen, then after a rotation there and another one back.
        viewport.resize(1600, 2560, 10.0)
        assertEquals(place, place(viewport))
        viewport.resize(2560, 1600, 10.0)
        assertEquals("the top of the screen", place[2], viewport.yMmAt(0f), 0.0)
        assertEquals(place[0], viewport.zoom, 0.0)
    }

    private fun place(viewport: Viewport) =
        listOf(viewport.zoom, viewport.xMmAt(0f), viewport.yMmAt(0f))

    @Test
    fun `a notebook without pages loads nothing`() {
        session.setPages(emptyList())
        assertTrue(session.loadedPages.isEmpty())
        assertEquals(PageLayout.NO_PAGE, session.currentPage.value)
    }

    /** A place just before a page of the session, which is not the first one. */
    private fun keyBefore(page: Page): FractionalIndex {
        val previous = session.pages[session.pages.indexOf(page) - 1]
        return FractionalIndex.between(previous.orderKey, page.orderKey)
    }

    /** Puts the top of a page 10 mm above the top of the screen. */
    private fun scrollTo(page: Int) {
        session.viewport.scrollBy(0f, session.viewport.pageTopPx(page) + 100f)
        session.onViewportChanged()
    }
}
