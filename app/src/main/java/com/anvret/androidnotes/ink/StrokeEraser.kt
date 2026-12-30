package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID

private const val NO_POINTER = -1

/**
 * Deletes the strokes that the eraser touches, on every page it crosses: [start], [addPoint] and
 * [erase] for each event, then [lift] or [finish]. What it touches is found between the points too,
 * so a fast move misses nothing. Without Android, to test it. Main thread only.
 *
 * A move allocates nothing, unless it touches a stroke.
 */
class StrokeEraser(private val session: EditorSession, private val hitTest: StrokeHitTest) {
    private var erasing: NotebookInk.Erasing? = null
    private var onlyTool: StrokeTool? = null

    /** The pointer that erases. Without a gesture, no pointer has this ID. */
    var pointerId = NO_POINTER
        private set

    /** On the page, so it follows the zoom. */
    private var radiusMm = 0f

    // The points since the last [erase], after the last one before it. In view pixels.
    private var xs = FloatArray(INITIAL_CAPACITY)
    private var ys = FloatArray(INITIAL_CAPACITY)
    private var size = 0

    // Used again for every event.
    private val path = TipPath()
    private val touched = ArrayList<PageStroke>()

    /** The [PageInk.origin] of the pages given to [hitTest], by page ID. */
    private val prepared = HashMap<UUID, Any>()
    private var preparedTool: StrokeTool? = null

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
    fun start(pointerId: Int, xPx: Float, yPx: Float): Boolean {
        finish()
        if (!xPx.isFinite() || !yPx.isFinite()) return false
        radiusMm = session.toolSettings.eraser.size / MICROMETERS_PER_MM / 2
        onlyTool = eraserTool()
        erasing = session.ink.startErasing()
        this.pointerId = pointerId
        size = 0
        addPoint(xPx, yPx)
        // Again: strokes may have been written since.
        prepared.clear()
        prepare()
        erase()
        return true
    }

    /**
     * Gets the pages on screen ready to be erased, off the main thread. Cheap to call again: it
     * does each page once.
     */
    fun prepare() {
        val viewport = session.viewport
        val tool = eraserTool()
        if (tool != preparedTool) prepared.clear()
        preparedTool = tool
        for (index in viewport.firstVisiblePage..viewport.lastVisiblePage) {
            val page = session.pages[index]
            val ink = session.ink.pageInk(page.id) ?: continue
            if (ink.readOnly != null || prepared[page.id] === ink.origin) continue
            if (prepared.size >= MAX_PREPARED) prepared.clear()
            prepared[page.id] = ink.origin
            hitTest.prepare(ink, viewport.visiblePart(index), tool)
        }
    }

    private fun eraserTool() =
        if (session.toolSettings.eraser.highlighterOnly) StrokeTool.HIGHLIGHTER else null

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
     * A pointer is lifted: the end of the gesture if it is the one that erases.
     *
     * @param isCanceled the system took the pointer for something else: its last place is ignored
     */
    fun lift(pointerId: Int, xPx: Float, yPx: Float, isCanceled: Boolean) {
        if (!isErasing || pointerId != this.pointerId) return
        if (!isCanceled) {
            addPoint(xPx, yPx)
            erase()
        }
        finish()
    }

    /**
     * The eraser is up, or was interrupted. What it erased is saved, as one edit for the undo. Does
     * nothing if it is already up.
     */
    fun finish() {
        val erasing = erasing ?: return
        this.erasing = null
        pointerId = NO_POINTER
        erasing.finish()
    }

    private companion object {
        /** More than the points of one event. */
        const val INITIAL_CAPACITY = 64

        /** More than the pages on screen. Beyond, all are prepared again. */
        const val MAX_PREPARED = 32
    }
}
