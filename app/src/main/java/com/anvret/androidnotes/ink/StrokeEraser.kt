package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokeTool

/**
 * Deletes the strokes that the eraser touches, on every page it crosses: [start], [addPoint] and
 * [erase] for each event, then [finish]. What it touches is found between the points too, so a fast
 * move misses nothing. Without Android, to test it. Main thread only.
 *
 * A move allocates nothing, unless it touches a stroke.
 */
class StrokeEraser(private val session: EditorSession, private val hitTest: StrokeHitTest) {
    private var erasing: NotebookInk.Erasing? = null
    private var onlyTool: StrokeTool? = null

    /** On the page, so it follows the zoom. */
    private var radiusMm = 0f

    // The points since the last [erase], after the last one before it. In view pixels.
    private var xs = FloatArray(INITIAL_CAPACITY)
    private var ys = FloatArray(INITIAL_CAPACITY)
    private var size = 0

    // Used again for every event.
    private val path = TipPath()
    private val touched = ArrayList<PageStroke>()

    val isErasing: Boolean
        get() = erasing != null

    val radiusPx: Float
        get() = radiusMm * session.viewport.pixelsPerMm.toFloat()

    /** Where the eraser is, in view pixels. Only while [isErasing]. */
    val xPx: Float
        get() = xs[size - 1]

    val yPx: Float
        get() = ys[size - 1]

    /** The eraser lands. Returns false if the place is not a number: nothing starts. */
    fun start(xPx: Float, yPx: Float): Boolean {
        finish()
        if (!xPx.isFinite() || !yPx.isFinite()) return false
        val settings = session.toolSettings.eraser
        radiusMm = settings.size / MICROMETERS_PER_MM / 2
        onlyTool = if (settings.highlighterOnly) StrokeTool.HIGHLIGHTER else null
        erasing = session.ink.startErasing()
        size = 0
        addPoint(xPx, yPx)
        for (index in visiblePages()) {
            session.ink.pageInk(session.pages[index].id)?.let(hitTest::prepare)
        }
        erase()
        return true
    }

    fun addPoint(xPx: Float, yPx: Float) {
        if (!xPx.isFinite() || !yPx.isFinite()) return
        if (size == xs.size) {
            xs = xs.copyOf(size * 2)
            ys = ys.copyOf(size * 2)
        }
        xs[size] = xPx
        ys[size] = yPx
        size++
    }

    /** Deletes what the eraser touched since the last call. */
    fun erase() {
        val erasing = erasing ?: return
        val viewport = session.viewport
        val scale = viewport.pixelsPerMm.toFloat()
        for (index in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            val page = session.pages[index]
            // Still being read, or read-only.
            val ink = session.ink.pageInk(page.id) ?: continue
            if (ink.readOnly != null) continue
            val left = viewport.pageLeftPx(index)
            val top = viewport.pageTopPx(index)
            path.start(radiusMm)
            for (point in 0 until size) {
                path.add((xs[point] - left) / scale, (ys[point] - top) / scale)
            }
            path.findTouched(ink, page.size, hitTest, onlyTool, touched)
            if (touched.isEmpty()) continue
            erasing.erase(page, touched)
            touched.clear()
        }
        xs[0] = xs[size - 1]
        ys[0] = ys[size - 1]
        size = 1
    }

    /**
     * The eraser is up, or was interrupted. What it erased stays erased, and is one edit for the
     * undo. Does nothing if it is already up.
     */
    fun finish() {
        val erasing = erasing ?: return
        this.erasing = null
        erasing.finish()
    }

    private fun visiblePages() = session.viewport.firstVisiblePage..session.viewport.lastVisiblePage

    private companion object {
        /** More than the points of one event. */
        const val INITIAL_CAPACITY = 64
    }
}
