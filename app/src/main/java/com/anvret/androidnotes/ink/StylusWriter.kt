package com.anvret.androidnotes.ink

import android.graphics.Matrix
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.anvret.androidnotes.model.StrokeTool

/** Ink gives finished strokes back within 500 ms. Beyond that, the fingers do not wait for it. */
private const val HAND_OVER_LIMIT_MS = 1_000L

/**
 * Turns the events of the stylus into strokes: wet ones on screen, drawn by ink in the front
 * buffer, then finished ones in the [EditorSession].
 *
 * The real points are recorded here ([StrokeRecorder]), and ink is given those, never the events.
 * So a stroke is saved when the pen is up, without waiting for ink to hand it over. Nothing on the
 * way of a move event allocates, except inside the libraries.
 *
 * The [parent] shows the wet strokes over everything it draws. Main thread only.
 */
class StylusWriter(
    private val parent: ViewGroup,
    private val session: EditorSession,
    private val dryLayer: DryLayer,
) : InProgressStrokesFinishedListener {
    private class Writing(
        val id: InProgressStrokeId,
        val pointerId: Int,
        val target: NotebookInk.Target,
        val tool: StrokeTool,
        val color: Int,
        val width: Int,
    )

    private var wetView: InProgressStrokesView? = null
    private var predictor = MotionEventPredictor.newInstance(parent)
    private val recorder = StrokeRecorder()

    /** The stroke being drawn. */
    private var writing: Writing? = null
    private val waiting = WaitingStrokes<InProgressStrokeId>(session.ink)
    private var lastFinishMs = 0L

    // Used again for every event.
    private val realInputs = MutableStrokeInputBatch()
    private val predictedInputs = MutableStrokeInputBatch()
    private val pageToView = Matrix()

    // The last brush, kept with what it was made from.
    private var brush: Brush? = null
    private var brushTool = StrokeTool.PEN
    private var brushColor = 0
    private var brushWidth = 0

    /** Called when the stylus lands: the pages must not move under it. */
    var onLand: (() -> Unit)? = null

    /** Called when the stylus lands on a page that is read-only. */
    var onReadOnlyPage: (() -> Unit)? = null

    /**
     * Whether wet strokes are on screen at [timeMs]. They do not follow the pages, which therefore
     * must stay in place.
     */
    fun holdsPages(timeMs: Long): Boolean =
        writing != null || (!waiting.isEmpty && timeMs - lastFinishMs < HAND_OVER_LIMIT_MS)

    /** Shows the wet layer. Does nothing if it is already there. */
    fun open() {
        if (wetView != null) return
        val view = InProgressStrokesView(parent.context)
        parent.addView(view, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        view.addFinishedStrokesListener(this)
        // Otherwise the first stroke pays for the initialization.
        view.eagerInit()
        wetView = view
    }

    /**
     * Removes the wet layer, because its surface goes away or changes. The unfinished stroke is
     * dropped, the finished ones become dry. Ink 1.0.0 may never hand over the strokes it had when
     * its surface went away, nor those that follow: [open] starts again with a new view.
     */
    fun close() {
        val view = wetView ?: return
        cancel()
        wetView = null
        view.clearFinishedStrokesListeners()
        parent.removeView(view)
        waiting.handOverAll()
    }

    /**
     * To call with every event. [isIgnored] if its pointer landed on what floats over the pages.
     */
    fun onTouchEvent(event: MotionEvent, isIgnored: Boolean) {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                // The end of the last stroke never came.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) cancel()
                val isStylus = event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS
                if (isStylus && !isIgnored && writing == null) start(event, index)
            }
            MotionEvent.ACTION_MOVE -> extend(event)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(index) != writing?.pointerId) return
                predictor.record(event)
                // The system took the stylus for something else.
                if (event.flags and MotionEvent.FLAG_CANCELED != 0) cancel() else finish(event)
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
    }

    private fun start(event: MotionEvent, index: Int) {
        val wetView = wetView ?: return
        onLand?.invoke()
        val tool = session.tool.strokeTool ?: return
        val viewport = session.viewport
        val pageIndex = viewport.pageAt(event.getX(index), event.getY(index))
        if (pageIndex == PageLayout.NO_PAGE) return
        val page = session.pages[pageIndex]
        val target = session.ink.target(page)
        if (target == null) {
            onReadOnlyPage?.invoke()
            return
        }
        parent.requestUnbufferedDispatch(event)
        predictor.record(event)

        val left = viewport.pageLeftPx(pageIndex)
        val top = viewport.pageTopPx(pageIndex)
        recorder.start(left, top, viewport.pixelsPerMm, event.eventTime)
        record(event, index)
        if (recorder.size == 0) return
        val scale = viewport.pixelsPerMm.toFloat()
        pageToView.setScale(scale, scale)
        pageToView.postTranslate(left, top)
        val settings = session.toolSettings.brush(tool)
        val id =
            wetView.startStroke(
                inkInput(recorder.x(0), recorder.y(0), recorder.t(0)),
                brush(tool, settings.color, settings.width),
                pageToView,
            )
        writing =
            Writing(id, event.getPointerId(index), target, tool, settings.color, settings.width)
    }

    private fun extend(event: MotionEvent) {
        val writing = writing ?: return
        val index = event.findPointerIndex(writing.pointerId)
        if (index < 0) return
        predictor.record(event)
        val first = recorder.size
        recordHistory(event, index)
        record(event, index)
        fillRealInputs(first)
        predict(writing.pointerId)
        wetView?.addToStroke(realInputs, writing.id, predictedInputs)
    }

    private fun finish(event: MotionEvent) {
        val writing = writing ?: return
        this.writing = null
        val index = event.actionIndex
        val first = recorder.size
        recordHistory(event, index)
        fillRealInputs(first)
        record(event, index)
        // Saved first: whatever ink does next, the stroke is safe.
        val stroke =
            session.ink.addWetStroke(
                writing.target,
                writing.tool,
                writing.color,
                writing.width,
                recorder.toPoints(),
            )
        if (stroke == null) {
            wetView?.cancelStroke(writing.id)
            onReadOnlyPage?.invoke()
            return
        }
        waiting.add(writing.id, stroke.stroke.id)
        lastFinishMs = event.eventTime
        val last = recorder.size - 1
        predictedInputs.clear()
        wetView?.addToStroke(realInputs, writing.id, predictedInputs)
        wetView?.finishStroke(
            inkInput(recorder.x(last), recorder.y(last), recorder.t(last)),
            writing.id,
        )
        dryLayer.warmUp(stroke)
    }

    private fun cancel() {
        val writing = writing ?: return
        this.writing = null
        wetView?.cancelStroke(writing.id)
        // It did not see the end of the stroke, and would mix this pointer with the next ones.
        predictor = MotionEventPredictor.newInstance(parent)
    }

    /** The strokes join the dry layer and leave the wet one in the same frame. */
    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        waiting.handOver(strokes.keys)
        parent.invalidate()
        wetView?.removeFinishedStrokes(strokes.keys)
    }

    // Points

    private fun record(event: MotionEvent, index: Int) {
        recorder.add(
            event.getX(index),
            event.getY(index),
            event.eventTime,
            event.getPressure(index),
            event.getAxisValue(MotionEvent.AXIS_TILT, index),
            event.getOrientation(index),
        )
    }

    /** The points the screen measured since the last event. */
    private fun recordHistory(event: MotionEvent, index: Int) {
        for (position in 0 until event.historySize) {
            recorder.add(
                event.getHistoricalX(index, position),
                event.getHistoricalY(index, position),
                event.getHistoricalEventTime(position),
                event.getHistoricalPressure(index, position),
                event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, index, position),
                event.getHistoricalOrientation(index, position),
            )
        }
    }

    private fun fillRealInputs(first: Int) {
        realInputs.clear()
        for (point in first until recorder.size) {
            realInputs.addPoint(recorder.x(point), recorder.y(point), recorder.t(point))
        }
    }

    /** Only shown, never recorded. */
    private fun predict(pointerId: Int) {
        predictedInputs.clear()
        val prediction = predictor.predict() ?: return
        try {
            val index = prediction.findPointerIndex(pointerId)
            if (index < 0) return
            // Ink refuses the real points too if a predicted one does not come after them.
            var lastT = recorder.t(recorder.size - 1)
            for (position in 0..prediction.historySize) {
                val isLast = position == prediction.historySize
                val timeMs =
                    if (isLast) prediction.eventTime
                    else prediction.getHistoricalEventTime(position)
                val t = recorder.strokeTime(timeMs)
                val xPx =
                    if (isLast) prediction.getX(index)
                    else prediction.getHistoricalX(index, position)
                val yPx =
                    if (isLast) prediction.getY(index)
                    else prediction.getHistoricalY(index, position)
                if (t <= lastT || !xPx.isFinite() || !yPx.isFinite()) continue
                predictedInputs.addPoint(recorder.pageX(xPx), recorder.pageY(yPx), t)
                lastT = t
            }
        } finally {
            prediction.recycle()
        }
    }

    private fun brush(tool: StrokeTool, color: Int, width: Int): Brush {
        val last = brush
        if (last != null && tool == brushTool && color == brushColor && width == brushWidth) {
            return last
        }
        brushTool = tool
        brushColor = color
        brushWidth = width
        return inkBrush(tool, color, width).also { brush = it }
    }
}
