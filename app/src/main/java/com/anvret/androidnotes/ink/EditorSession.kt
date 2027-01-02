package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.ToolSettings
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pages kept ready on each side of those on screen. */
private const val LOADED_AROUND = 2

/** What a gesture of the stylus does, from where it lands. */
enum class Landing {
    /** What its tool does. */
    TOOL,

    /** The same, unless it turns out to be a tap: that one was only to drop the selection. */
    TOOL_UNLESS_TAP,
}

/**
 * An open notebook: its pages, their [ink], which of them are loaded, the part on screen and the
 * undo [history], and the [selection]. It outlives the [InkCanvasView], which is created again when
 * the tablet rotates. Main thread only.
 */
class EditorSession(val ink: NotebookInk, val history: EditHistory) {
    val viewport = Viewport()

    /** Keeps its place as long as the notebook is open. */
    val ruler = Ruler()

    /** Called when the ruler appears or disappears. Set by the view while it is on screen. */
    var onRulerChanged: (() -> Unit)? = null

    /** The strokes and images chosen with the lasso. */
    val selection = InkSelection(ink)

    /** The image chosen with a finger. Never together with [selection]. */
    val images = ImageSelection(ink)

    /** The locked images of a page, to unlock some. Never together with a selected one. */
    val unlocking = ImageUnlocking(ink)

    /** The fingers crop an image or unlock some: nothing else must end that by accident. */
    val isEditingImages: Boolean
        get() = images.crop != null || unlocking.page != null

    /** What the stylus does, to read when it lands: a button can give it another tool. */
    val tools = ToolSwitch()

    /** The tool chosen in the toolbar. Set by the ViewModel. */
    var tool: Tool
        get() = tools.chosen
        set(value) {
            tools.choose(value)
            if (value != Tool.LASSO) selection.clear()
        }

    /** Called when the stylus gets another tool. Set by the view while it is on screen. */
    var onToolChanged: (() -> Unit)? = null

    /** What each tool works with, to read when the stylus lands. Set by the ViewModel. */
    var toolSettings = ToolSettings()

    /**
     * Whether a scribble of the pen erases, to read when it is lifted. Set by the ViewModel. Off
     * until the setting is known: the user may have turned it off.
     */
    var scribbleToErase = false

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
    private var pageToShow: PageToShow? = null

    /**
     * Called after [pages] changed, or after [showPage] scrolled. Set by the view while it is on
     * screen.
     */
    var onPagesChanged: (() -> Unit)? = null

    /** To call when an image was imported: its file may have been missing. Set by the view. */
    var onAssetStored: (() -> Unit)? = null

    /** Called when [showPage] scrolls, to stop a scroll still in motion. Set by the view too. */
    var onPageShown: (() -> Unit)? = null

    /** Called by [finishGestures]. Set by the view while it is on screen. */
    var onFinishGestures: (() -> Unit)? = null

    /** The last list given to [updatePages], if a part of it waits for the end of a touch. */
    private var waitingPages: List<Page>? = null

    /** Called when [pages] followed the notebook, see [updatePages]. Set by the ViewModel. */
    var onPagesUpdated: (() -> Unit)? = null

    /** Called once the selections followed a change of the ink. Set by the ViewModel. */
    var onInkFollowed: (() -> Unit)? = null

    init {
        ink.onStrokesChanged = ::followInk
        ink.touches.onEnd = { waitingPages?.let { updatePages(it) } }
        selection.onActiveChanged = { isActive ->
            tools.hasSelection = isActive
            if (isActive) dropImages()
        }
        images.onSelected = {
            selection.clear()
            unlocking.stop()
        }
        unlocking.onStarted = {
            selection.clear()
            images.clear()
        }
        tools.onChanged = { onToolChanged?.invoke() }
    }

    private fun followInk() {
        selection.follow()
        images.follow()
        unlocking.follow()
        onInkFollowed?.invoke()
    }

    /** What a finger was doing to the images is over. */
    private fun dropImages() {
        images.clear()
        unlocking.stop()
    }

    /**
     * To call when the user leaves the notebook, before the view goes away: the stylus may still be
     * down, and what it wrote is then saved.
     */
    fun finishGestures() {
        onFinishGestures?.invoke()
    }

    /**
     * Follows the pages of the notebook. What a merge changed waits as long as something touches
     * the screen: another page must not come under the eraser or the lasso. What the user does to
     * the pages shows at once.
     */
    fun updatePages(latest: List<Page>) {
        val shown = if (ink.touches.isDown) ink.mergedPages.removeFrom(latest, pages) else latest
        if (shown === latest) {
            waitingPages = null
            ink.mergedPages.onShown(latest)
        } else {
            waitingPages = latest
            if (shown == pages) return
        }
        setPages(shown)
        onPagesUpdated?.invoke()
    }

    /** The page being read stays in place when others are added, removed or moved around it. */
    fun setPages(pages: List<Page>) {
        val oldIndex = viewport.currentPage
        val readId = this.pages.getOrNull(oldIndex)?.id
        val newIndex = pages.indexOfFirst { it.id == readId }
        val layout = PageLayout(pages.map { it.size })
        moveRuler(pages, layout)
        this.pages = pages
        if (newIndex >= 0) viewport.changeLayout(layout, oldIndex, newIndex)
        else viewport.layout = layout
        scrollToPageToShow()
        onViewportChanged()
        // The same places can now be other pages.
        loadInk()
        onPagesChanged?.invoke()
    }

    /** The ruler goes with the page it lies on. In a gap, that is the page below. */
    private fun moveRuler(newPages: List<Page>, newLayout: PageLayout) {
        val oldLayout = viewport.layout
        val oldIndex = oldLayout.firstPageEndingBelow(ruler.centerYMm).coerceAtMost(pages.lastIndex)
        val id = pages.getOrNull(oldIndex)?.id
        ruler.followPages(oldLayout, newLayout, oldIndex, newPages.indexOfFirst { it.id == id })
    }

    fun showRuler(isShown: Boolean) {
        if (isShown == ruler.isShown) return
        if (isShown) ruler.show(viewport) else ruler.hide()
        onRulerChanged?.invoke()
    }

    /**
     * The stylus lands. It writes on a selected image too, which is dropped: its handles would hide
     * the ink. The same for the locked images to choose from. The selection made with a button is
     * dropped by any gesture outside it. The tool of the gesture is then the one of [tools].
     *
     * @param isOnSelection whether it lands on what the selection can be grabbed by
     * @param isSelectionVisible whether a part of the selection is on screen: nobody taps to drop
     *   what they do not see
     */
    fun land(isOnSelection: Boolean, isSelectionVisible: Boolean): Landing {
        dropImages()
        if (tools.isOnlyForSelection) {
            if (isOnSelection) return Landing.TOOL
            selection.clear()
            return if (isSelectionVisible) Landing.TOOL_UNLESS_TAP else Landing.TOOL
        }
        if (tools.tool.value != Tool.LASSO) selection.clear()
        return Landing.TOOL
    }

    /** The index in [pages] of a page on screen, or [PageLayout.NO_PAGE]. Does not allocate. */
    fun visiblePageIndex(id: UUID): Int {
        for (index in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            if (pages[index].id == id) return index
        }
        return PageLayout.NO_PAGE
    }

    /** A point of the view on a page of [pages], in millimeters. Null if the page is not there. */
    fun pointOnPage(id: UUID, xPx: Float, yPx: Float): MmPoint? {
        val index = pages.indexOfFirst { it.id == id }
        if (index < 0) return null
        val scale = viewport.pixelsPerMm.toFloat()
        return MmPoint(
            (xPx - viewport.pageLeftPx(index)) / scale,
            (yPx - viewport.pageTopPx(index)) / scale,
        )
    }

    /** Scrolls to a page, now or when it arrives: the list follows a page action a bit later. */
    fun showPage(id: UUID) = show(PageToShow(id, Long.MIN_VALUE, evenOnScreen = true))

    /**
     * Like [showPage], but does not scroll if the page is already on screen. Waits for the version
     * of the page saved at [updatedAt], or a newer one: undoing a move gives it another place.
     */
    fun revealPage(id: UUID, updatedAt: Long = Long.MIN_VALUE) =
        show(PageToShow(id, updatedAt, evenOnScreen = false))

    private fun show(page: PageToShow) {
        pageToShow = page
        if (!scrollToPageToShow()) return
        onViewportChanged()
        onPagesChanged?.invoke()
    }

    private fun scrollToPageToShow(): Boolean {
        val target = pageToShow ?: return false
        val index = pages.indexOfFirst {
            it.id == target.id && it.updatedAt >= target.updatedAt
        }
        if (index < 0) return false
        pageToShow = null
        val isOnScreen = index in viewport.firstVisiblePage..viewport.lastVisiblePage
        if (isOnScreen && !target.evenOnScreen) return false
        viewport.scrollToPage(index)
        onPageShown?.invoke()
        return true
    }

    /** To call after every change of [viewport]. Does nothing while the same pages are shown. */
    fun onViewportChanged() {
        val first = (viewport.firstVisiblePage - LOADED_AROUND).coerceAtLeast(0)
        val last = (viewport.lastVisiblePage + LOADED_AROUND).coerceAtMost(pages.lastIndex)
        if (first != loadedPages.first || last != loadedPages.last) {
            loadedPages = first..last
            loadInk()
        }
        // Compared first, because a StateFlow boxes its value and takes a lock.
        if (viewport.currentPage != shownPage) {
            shownPage = viewport.currentPage
            _currentPage.value = shownPage
        }
    }

    private fun loadInk() {
        ink.keepLoaded(pages.slice(loadedPages))
        followInk()
    }

    private class PageToShow(val id: UUID, val updatedAt: Long, val evenOnScreen: Boolean)
}
