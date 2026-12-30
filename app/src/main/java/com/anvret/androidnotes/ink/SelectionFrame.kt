package com.anvret.androidnotes.ink

/**
 * The frame around the selected strokes, in view pixels: what is drawn, and where the stylus grabs
 * them. Cut at the edges of the page, like them. Never allocates. Main thread only.
 *
 * @param paddingPx between the ink and the frame
 * @param minGrabPx the smallest side of the area where the stylus grabs a small selection
 */
class SelectionFrame(
    private val session: EditorSession,
    private val paddingPx: Float,
    private val minGrabPx: Float,
) {
    var left = 0f
        private set

    var top = 0f
        private set

    var right = 0f
        private set

    var bottom = 0f
        private set

    /** Follows the selection, its move and the viewport. False if its page is not on screen. */
    fun update(): Boolean {
        val selected = session.selection.selected ?: return false
        val index = session.visiblePageIndex(selected.pageId)
        if (index == PageLayout.NO_PAGE) return false
        val viewport = session.viewport
        val scale = viewport.pixelsPerMm.toFloat()
        val page = session.pages[index].size
        val bounds = selected.bounds
        val x = selected.moveX / MICROMETERS_PER_MM
        val y = selected.moveY / MICROMETERS_PER_MM
        val pageLeft = viewport.pageLeftPx(index)
        val pageTop = viewport.pageTopPx(index)
        left = pageLeft + (bounds.left + x).coerceIn(0f, page.widthMm) * scale - paddingPx
        top = pageTop + (bounds.top + y).coerceIn(0f, page.heightMm) * scale - paddingPx
        right = pageLeft + (bounds.right + x).coerceIn(0f, page.widthMm) * scale + paddingPx
        bottom = pageTop + (bounds.bottom + y).coerceIn(0f, page.heightMm) * scale + paddingPx
        return true
    }

    /** Whether the stylus grabs the strokes there. To call after [update]. */
    fun contains(xPx: Float, yPx: Float): Boolean {
        val extraX = ((minGrabPx - (right - left)) / 2).coerceAtLeast(0f)
        val extraY = ((minGrabPx - (bottom - top)) / 2).coerceAtLeast(0f)
        return xPx >= left - extraX &&
            xPx <= right + extraX &&
            yPx >= top - extraY &&
            yPx <= bottom + extraY
    }
}
