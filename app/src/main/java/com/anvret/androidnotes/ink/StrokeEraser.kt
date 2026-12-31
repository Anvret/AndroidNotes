package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.hypot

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

    /** Nothing is erased before the pointer went this far. */
    private var slopPx = 0f

    /** On the page, so it follows the zoom. */
    private var radiusMm = 0f

    // The points since the last [erase], after the last one before it. In view pixels.
    private var xs = FloatArray(INITIAL_CAPACITY)
    private var ys = FloatArray(INITIAL_CAPACITY)
    private var size = 0

    // Used again for every event.
    private val path = TipPath()
    private val touched = ArrayList<PageStroke>()

    private val preparations = HitPreparations(session, hitTest)

    val isErasing: Boolean
        get() = erasing != null

    val radiusPx: Float
        get() = radiusMm * session.viewport.pixelsPerMm.toFloat()

    /** Where the eraser is, in view pixels. Only while [isErasing]. */
    val xPx: Float
        get() = xs[size - 1]

    val yPx: Float
        get() = ys[size - 1]

    /**
     * The eraser lands. Returns false if the place is not a number: nothing starts.
     *
     * @param slopPx how far it must go to erase, from where it landed: a tap then erases nothing
     */
    fun start(pointerId: Int, xPx: Float, yPx: Float, slopPx: Float = 0f): Boolean {
        finish()
        if (!xPx.isFinite() || !yPx.isFinite()) return false
        prepare()
        radiusMm = session.toolSettings.eraser.size / MICROMETERS_PER_MM / 2
        onlyTool = eraserTool()
        erasing = session.ink.startErasing()
        this.pointerId = pointerId
        this.slopPx = slopPx
        size = 0
        addPoint(xPx, yPx)
        erase()
        return true
    }

    /** See [HitPreparations.prepare]. Not during a gesture, which changes the ink all the time. */
    fun prepare() {
        if (!isErasing) preparations.prepare(eraserTool())
    }

    /** The eraser is not chosen any more, or the view goes away. */
    fun cancelPreparation() = preparations.cancel()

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
        if (slopPx > 0f) {
            if (!isFar()) return
            slopPx = 0f
        }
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

    /** Whether a point is far enough from the first one. They are all kept until then. */
    private fun isFar(): Boolean {
        for (point in 1 until size) {
            if (hypot(xs[point] - xs[0], ys[point] - ys[0]) >= slopPx) return true
        }
        return false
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
    }
}
