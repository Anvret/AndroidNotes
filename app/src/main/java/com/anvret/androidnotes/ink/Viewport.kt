package com.anvret.androidnotes.ink

/**
 * What part of the pages the screen shows. The only place that converts between the pixels of the
 * view and the millimeters of the pages.
 *
 * The position is kept in millimeters, so it survives a rotation of the tablet. Nothing here
 * allocates: it runs for every touch event and every frame. Main thread only.
 */
class Viewport {
    /** Pixels per millimeter of paper at 100% zoom, where a page has its real size. */
    private var realScale = 1.0

    /** The size of the screen. */
    var widthPx = 0
        private set

    var heightPx = 0
        private set

    /** The distance from the middle of the screen to the axis of the pages. */
    private var centerXMm = 0.0
    private var topMm = 0.0

    /** How far the pages are pulled up past their end, see [NewPageSwipe]. Kept by every zoom. */
    var overscrollPx = 0f

    var layout = PageLayout(emptyList())
        set(value) {
            field = value
            settle()
        }

    var zoom = 1.0
        private set

    val pixelsPerMm: Double
        get() = realScale * zoom

    /** The pages on screen. There is none when [lastVisiblePage] is before [firstVisiblePage]. */
    var firstVisiblePage = 0
        private set

    var lastVisiblePage = PageLayout.NO_PAGE
        private set

    /** The page in the middle of the screen, or [PageLayout.NO_PAGE] in an empty notebook. */
    var currentPage = PageLayout.NO_PAGE
        private set

    /** Changes the pages. The page [oldIndex], now at [newIndex], stays in place on screen. */
    fun changeLayout(newLayout: PageLayout, oldIndex: Int, newIndex: Int) {
        topMm += newLayout.topMm(newIndex) - layout.topMm(oldIndex)
        layout = newLayout
    }

    fun resize(widthPx: Int, heightPx: Int, realScale: Double) {
        this.widthPx = widthPx
        this.heightPx = heightPx
        this.realScale = realScale
        settle()
    }

    /** Moves the screen over the pages, towards the bottom right if the distances are positive. */
    fun scrollBy(xPx: Float, yPx: Float) {
        centerXMm += xPx / pixelsPerMm
        topMm += yPx / pixelsPerMm
        settle()
    }

    /** Brings the top of a page, with the gap above it, to the top of the screen if it can. */
    fun scrollToPage(index: Int) {
        topMm = layout.topMm(index) - PAGE_GAP_MM
        settle()
    }

    /** Multiplies the zoom. The point of the page under the focus stays there, if it can. */
    fun zoomBy(factor: Float, focusXPx: Float, focusYPx: Float) {
        val xMm = xMmAt(focusXPx)
        val yMm = yMmAt(focusYPx)
        zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        centerXMm = xMm - (focusXPx - widthPx / 2.0) / pixelsPerMm
        topMm = yMm - (focusYPx + overscrollPx) / pixelsPerMm
        settle()
    }

    /** How far the screen can still move in each direction, in pixels. */
    val roomLeftPx: Float
        get() = ((centerXMm + maxCenterXMm) * pixelsPerMm).toFloat()

    val roomRightPx: Float
        get() = ((maxCenterXMm - centerXMm) * pixelsPerMm).toFloat()

    val roomAbovePx: Float
        get() = (topMm * pixelsPerMm).toFloat()

    val roomBelowPx: Float
        get() = ((maxTopMm - topMm) * pixelsPerMm).toFloat()

    fun pageLeftPx(index: Int): Float =
        (widthPx / 2.0 + (layout.leftMm(index) - centerXMm) * pixelsPerMm).toFloat()

    fun pageTopPx(index: Int): Float =
        ((layout.topMm(index) - topMm) * pixelsPerMm - overscrollPx).toFloat()

    /** The part of a page that is on screen, in millimeters. It can go past the page. */
    fun visiblePart(index: Int): MmBox {
        val scale = pixelsPerMm.toFloat()
        val left = -pageLeftPx(index) / scale
        val top = -pageTopPx(index) / scale
        return MmBox(left, top, left + widthPx / scale, top + heightPx / scale)
    }

    /** The page under a point of the view, or [PageLayout.NO_PAGE]. */
    fun pageAt(xPx: Float, yPx: Float): Int = layout.pageAt(xMmAt(xPx), yMmAt(yPx))

    /** A point of the view in the millimeters of [PageLayout], and back. */
    fun xMmAt(xPx: Float): Double = centerXMm + (xPx - widthPx / 2.0) / pixelsPerMm

    fun yMmAt(yPx: Float): Double = topMm + (yPx + overscrollPx) / pixelsPerMm

    fun xPxOf(xMm: Double): Float = (widthPx / 2.0 + (xMm - centerXMm) * pixelsPerMm).toFloat()

    fun yPxOf(yMm: Double): Float = ((yMm - topMm) * pixelsPerMm - overscrollPx).toFloat()

    val screenWidthMm: Double
        get() = widthPx / pixelsPerMm

    private val maxCenterXMm: Double
        get() = ((layout.widthMm - widthPx / pixelsPerMm) / 2).coerceAtLeast(0.0)

    private val maxTopMm: Double
        get() = (layout.heightMm - heightPx / pixelsPerMm).coerceAtLeast(0.0)

    /** Brings the screen back over the pages, then finds the pages it shows. */
    private fun settle() {
        centerXMm = centerXMm.coerceIn(-maxCenterXMm, maxCenterXMm)
        topMm = topMm.coerceIn(0.0, maxTopMm)

        val heightMm = heightPx / pixelsPerMm
        firstVisiblePage = layout.firstPageEndingBelow(topMm)
        var last = firstVisiblePage
        while (last < layout.pageCount && layout.topMm(last) < topMm + heightMm) last++
        lastVisiblePage = last - 1

        currentPage =
            when {
                // The first and last pages may be too short to ever reach the middle.
                topMm <= 0.0 -> if (layout.pageCount == 0) PageLayout.NO_PAGE else 0
                topMm >= maxTopMm -> layout.pageCount - 1
                else -> layout.firstPageEndingBelow(topMm + heightMm / 2)
            }
    }

    companion object {
        const val MIN_ZOOM = 0.5
        const val MAX_ZOOM = 4.0
    }
}
