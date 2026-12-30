package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.ToolSettings
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pages kept ready on each side of those on screen. */
private const val LOADED_AROUND = 2

/**
 * An open notebook: its pages, which of them are loaded, and the part on screen. It outlives the
 * [InkCanvasView], which is created again when the tablet rotates. Main thread only.
 */
class EditorSession {
    val viewport = Viewport()

    /** What each tool works with, to read when the stylus lands. Set by the ViewModel. */
    var toolSettings = ToolSettings()

    var pages: List<Page> = emptyList()
        private set

    /** The indexes in [pages] of the pages on screen, plus [LOADED_AROUND] on each side. */
    var loadedPages: IntRange = IntRange.EMPTY
        private set

    private var shownPage = PageLayout.NO_PAGE
    private val _currentPage = MutableStateFlow(PageLayout.NO_PAGE)

    /** The index in [pages] of the page being read, or [PageLayout.NO_PAGE]. */
    val currentPage: StateFlow<Int> = _currentPage.asStateFlow()

    /** The page to scroll to as soon as it is in [pages]. */
    private var pageToShow: UUID? = null

    /**
     * Called after [pages] changed, or after [showPage] scrolled. Set by the view while it is on
     * screen.
     */
    var onPagesChanged: (() -> Unit)? = null

    /** Called when [showPage] scrolls, to stop a scroll still in motion. Set by the view too. */
    var onPageShown: (() -> Unit)? = null

    /** The page being read stays in place when others are added, removed or moved around it. */
    fun setPages(pages: List<Page>) {
        val oldIndex = viewport.currentPage
        val readId = this.pages.getOrNull(oldIndex)?.id
        val newIndex = pages.indexOfFirst { it.id == readId }
        val layout = PageLayout(pages.map { it.size })
        this.pages = pages
        if (newIndex >= 0) viewport.changeLayout(layout, oldIndex, newIndex)
        else viewport.layout = layout
        scrollToPageToShow()
        onViewportChanged()
        onPagesChanged?.invoke()
    }

    /** Scrolls to a page, now or when it arrives: the list follows a page action a bit later. */
    fun showPage(id: UUID) {
        pageToShow = id
        if (!scrollToPageToShow()) return
        onViewportChanged()
        onPagesChanged?.invoke()
    }

    private fun scrollToPageToShow(): Boolean {
        val index = pages.indexOfFirst { it.id == pageToShow }
        if (index < 0) return false
        pageToShow = null
        viewport.scrollToPage(index)
        onPageShown?.invoke()
        return true
    }

    /** To call after every change of [viewport]. Does nothing while the same pages are shown. */
    fun onViewportChanged() {
        val first = (viewport.firstVisiblePage - LOADED_AROUND).coerceAtLeast(0)
        val last = (viewport.lastVisiblePage + LOADED_AROUND).coerceAtMost(pages.lastIndex)
        if (first != loadedPages.first || last != loadedPages.last) loadedPages = first..last
        // Compared first, because a StateFlow boxes its value and takes a lock.
        if (viewport.currentPage != shownPage) {
            shownPage = viewport.currentPage
            _currentPage.value = shownPage
        }
    }
}
