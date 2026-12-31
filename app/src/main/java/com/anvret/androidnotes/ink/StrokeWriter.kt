package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool

/** Ink gives finished strokes back within 500 ms. Beyond that, it never will. */
const val HAND_OVER_LIMIT_MS = 1_000L

/** What draws the wet strokes. [K] is the ID it gives them. */
interface WetLayer<K> {
    /** The stroke is complete: draw its end, and hand it over when possible. */
    fun finish(key: K)

    /** Stop showing the stroke. */
    fun cancel(key: K)
}

/**
 * The life of the strokes of the stylus, from the pen down to the hand-over by the wet layer: which
 * pointer writes, when a stroke is saved, and whether the wet layer can still be trusted. Without
 * Android, to test it. Times are those of the events. Main thread only.
 *
 * @param onFreeStroke called with each finished stroke that followed no ruler, once it is saved and
 *   the wet layer knows
 */
class StrokeWriter<K>(
    private val ink: NotebookInk,
    private val wetLayer: WetLayer<K>,
    private val onFreeStroke: (Page, PageStroke) -> Unit = { _, _ -> },
) {
    private class Writing<K>(
        val key: K,
        val pointerId: Int,
        val target: NotebookInk.Target,
        val tool: StrokeTool,
        val color: Int,
        val width: Int,
        val opacity: Int?,
    )

    /** The stroke being drawn. */
    private var writing: Writing<K>? = null

    /** The stylus that is down, whether it draws or not. */
    private var penPointerId: Int? = null
    private val waiting = WaitingStrokes<K>(ink)
    private var lastFinishMs = 0L

    /** The last time the wet layer had something to do after a stroke. */
    private var lastWorkMs: Long? = null

    /** Whether the stylus is down, even if it draws nothing: a finger may then be the palm. */
    val isPenDown: Boolean
        get() = writing != null || penPointerId != null

    /** The wet layer's ID of the stroke being drawn. */
    val writingKey: K?
        get() = writing?.key

    /** The pointer that draws it. */
    val writingPointerId: Int?
        get() = writing?.pointerId

    /** Whether a pointer that lands starts a stroke. The palm may already be there. */
    fun canStart(isStylus: Boolean, isIgnored: Boolean): Boolean =
        isStylus && !isIgnored && writing == null

    fun start(
        key: K,
        pointerId: Int,
        target: NotebookInk.Target,
        tool: StrokeTool,
        color: Int,
        width: Int,
        opacity: Int? = null,
    ) {
        writing = Writing(key, pointerId, target, tool, color, width, opacity)
    }

    /** The stylus lands, wherever it is. Until it is lifted, nothing must move under it. */
    fun landPen(pointerId: Int) {
        penPointerId = pointerId
    }

    /** A pointer is lifted, or all of them are gone if it is null. */
    fun liftPen(pointerId: Int? = null) {
        if (pointerId == null || pointerId == penPointerId) penPointerId = null
    }

    /**
     * The pen is up. Saved first: whatever the wet layer does next, the stroke is safe. Returns
     * null if its page turned out to be read-only.
     *
     * @param isGuided whether the ruler moved some of its points: it is a line, never a scribble
     */
    fun finish(points: StrokePoints, timeMs: Long, isGuided: Boolean = false): PageStroke? {
        val writing = checkNotNull(writing) { "No stroke is being drawn" }
        val stroke =
            ink.addWetStroke(
                writing.target,
                writing.tool,
                writing.color,
                writing.width,
                points,
                writing.opacity,
            )
        if (stroke == null) {
            cancel(timeMs)
            return null
        }
        this.writing = null
        waiting.add(writing.key, stroke.stroke.id)
        lastFinishMs = timeMs
        lastWorkMs = timeMs
        wetLayer.finish(writing.key)
        if (!isGuided) onFreeStroke(writing.target.page, stroke)
        return stroke
    }

    /** Nothing is saved. */
    fun cancel(timeMs: Long) {
        val writing = writing ?: return
        this.writing = null
        lastWorkMs = timeMs
        wetLayer.cancel(writing.key)
    }

    /** The wet layer gives strokes back. */
    fun handOver(keys: Set<K>, timeMs: Long) {
        lastWorkMs = timeMs
        waiting.handOver(keys)
    }

    /**
     * Whether the pages must stay in place: the stylus is down, or wet strokes, which do not follow
     * the pages, are on screen.
     */
    fun holdsPages(timeMs: Long): Boolean =
        isPenDown || (!waiting.isEmpty && timeMs - lastFinishMs < HAND_OVER_LIMIT_MS)

    /**
     * Whether the strokes will never be handed over. Never while the pen is down: they rightly wait
     * for the end of that stroke.
     */
    fun isStuck(timeMs: Long): Boolean =
        writing == null && !waiting.isEmpty && timeMs - lastFinishMs >= HAND_OVER_LIMIT_MS

    /**
     * Whether losing its surface now would break the wet layer for good. Without a stroke, and once
     * its pause after a hand-over has ended, it starts again by itself.
     */
    fun needsNewWetLayer(timeMs: Long): Boolean {
        val lastWorkMs = lastWorkMs ?: return writing != null
        return writing != null || !waiting.isEmpty || timeMs - lastWorkMs < HAND_OVER_LIMIT_MS
    }

    /**
     * The wet layer is thrown away. The unfinished stroke is dropped, the finished ones become dry.
     * The layer is not told: drawing on a lost surface could crash its thread.
     */
    fun onWetLayerGone() {
        writing = null
        lastWorkMs = null
        waiting.handOverAll()
    }
}
