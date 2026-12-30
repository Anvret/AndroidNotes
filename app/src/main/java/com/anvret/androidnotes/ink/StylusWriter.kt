package com.anvret.androidnotes.ink

import android.graphics.Matrix
import android.os.SystemClock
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

/**
 * Turns the events of the stylus into strokes: wet ones on screen, drawn by ink in the front
 * buffer, then finished ones in the [EditorSession].
 *
 * The real points are recorded here ([StrokeRecorder]), and ink is given those, never the events.
 * So a stroke is saved when the pen is up, without waiting for ink to hand it over. Nothing on the
 * way of a move event allocates, except inside the libraries. What happens to a stroke is decided
 * in [StrokeWriter]; here are the events, the points and ink.
 *
 * The [parent] shows the wet strokes over everything it draws. Main thread only.
 */
class StylusWriter(
    private val parent: ViewGroup,
    private val session: EditorSession,
    private val dryLayer: DryLayer,
) : InProgressStrokesFinishedListener, WetLayer<InProgressStrokeId> {
    private var wetView: InProgressStrokesView? = null
    private var predictor = MotionEventPredictor.newInstance(parent)
    private val recorder = StrokeRecorder()

    /** Moves the points before they are recorded, and the predicted ones in the same way. */
    private val rulerGuide = RulerGuide()

    private val strokes = StrokeWriter(session.ink, this)

    /** Asked too early when the palm was there first: Android then only takes it from a move. */
    private var needsUnbufferedDispatch = false
    private val replaceIfStuck = Runnable {
        if (strokes.isStuck(SystemClock.uptimeMillis())) {
            close()
            open()
        }
    }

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

    /** See [StrokeWriter.isPenDown]. */
    val isPenDown: Boolean
        get() = strokes.isPenDown

    /** See [StrokeWriter.holdsPages]. */
    fun holdsPages(timeMs: Long): Boolean = strokes.holdsPages(timeMs)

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
     * The surface of the wet layer goes away or changes. Ink 1.0.0 may never hand over the strokes
     * it had then, nor those that follow, so [open] must start again with a new view. If it had
     * nothing to do the view is kept: each new one leaves a thread behind.
     */
    fun onSurfaceLost() {
        if (strokes.needsNewWetLayer(SystemClock.uptimeMillis())) close()
    }

    /** Removes the wet layer. The unfinished stroke is dropped, the finished ones become dry. */
    fun close() {
        val view = wetView ?: return
        wetView = null
        parent.removeCallbacks(replaceIfStuck)
        view.clearFinishedStrokesListeners()
        parent.removeView(view)
        if (strokes.writingKey != null) forgetPrediction()
        strokes.onWetLayerGone()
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
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    cancelStroke(event)
                    strokes.endRefusal()
                }
                val isStylus = event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS
                if (strokes.canStart(isStylus, isIgnored)) start(event, index)
            }
            MotionEvent.ACTION_MOVE -> extend(event)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP -> {
                strokes.endRefusal(event.getPointerId(index))
                if (event.getPointerId(index) != strokes.writingPointerId) return
                predictor.record(event)
                // The system took the stylus for something else.
                if (event.flags and MotionEvent.FLAG_CANCELED != 0) cancelStroke(event)
                else finish(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelStroke(event)
                strokes.endRefusal()
            }
        }
    }

    private fun start(event: MotionEvent, index: Int) {
        val wetView = wetView ?: return
        onLand?.invoke()
        val tool = session.tool.strokeTool ?: return
        val viewport = session.viewport
        val pageIndex = viewport.pageAt(event.getX(index), event.getY(index))
        if (pageIndex == PageLayout.NO_PAGE) return
        val settings = session.toolSettings.brush(tool)
        val widthMm = settings.width / MICROMETERS_PER_MM.toDouble()
        val isDrawn =
            rulerGuide.start(
                session.ruler,
                viewport,
                widthMm,
                event.getX(index),
                event.getY(index),
            )
        if (!isDrawn) {
            strokes.refuse(event.getPointerId(index))
            return
        }
        val page = session.pages[pageIndex]
        val target = session.ink.target(page)
        if (target == null) {
            onReadOnlyPage?.invoke()
            return
        }
        parent.requestUnbufferedDispatch(event)
        needsUnbufferedDispatch = event.actionMasked != MotionEvent.ACTION_DOWN
        predictor.record(event)

        val left = viewport.pageLeftPx(pageIndex)
        val top = viewport.pageTopPx(pageIndex)
        recorder.start(left, top, viewport.pixelsPerMm, event.eventTime)
        record(event, index)
        if (recorder.size == 0) return
        val scale = viewport.pixelsPerMm.toFloat()
        pageToView.setScale(scale, scale)
        pageToView.postTranslate(left, top)
        val id =
            wetView.startStroke(
                inkInput(recorder.x(0), recorder.y(0), recorder.t(0)),
                brush(tool, settings.color, settings.width),
                pageToView,
            )
        strokes.start(
            id,
            event.getPointerId(index),
            target,
            tool,
            settings.color,
            settings.width,
        )
    }

    private fun extend(event: MotionEvent) {
        val strokeId = strokes.writingKey ?: return
        val pointerId = strokes.writingPointerId ?: return
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return
        if (needsUnbufferedDispatch) {
            needsUnbufferedDispatch = false
            parent.requestUnbufferedDispatch(event)
        }
        predictor.record(event)
        val first = recorder.size
        recordHistory(event, index)
        record(event, index)
        fillRealInputs(first)
        predict(pointerId)
        wetView?.addToStroke(realInputs, strokeId, predictedInputs)
    }

    private fun finish(event: MotionEvent) {
        val index = event.actionIndex
        val first = recorder.size
        recordHistory(event, index)
        fillRealInputs(first)
        record(event, index)
        val stroke = strokes.finish(recorder.toPoints(), event.eventTime)
        if (stroke == null) {
            onReadOnlyPage?.invoke()
            return
        }
        dryLayer.warmUp(stroke)
        watchHandOver()
    }

    /** No stroke is being drawn any more: from now on, ink has no reason to wait. */
    private fun watchHandOver() {
        parent.removeCallbacks(replaceIfStuck)
        parent.postDelayed(replaceIfStuck, HAND_OVER_LIMIT_MS)
    }

    /** The end of the stroke. The points before the last one are in [realInputs]. */
    override fun finish(key: InProgressStrokeId) {
        val last = recorder.size - 1
        predictedInputs.clear()
        wetView?.addToStroke(realInputs, key, predictedInputs)
        wetView?.finishStroke(
            inkInput(recorder.x(last), recorder.y(last), recorder.t(last)),
            key,
        )
    }

    private fun cancelStroke(event: MotionEvent) {
        if (strokes.writingKey == null) return
        strokes.cancel(event.eventTime)
        forgetPrediction()
        watchHandOver()
    }

    override fun cancel(key: InProgressStrokeId) {
        wetView?.cancelStroke(key)
    }

    /** It did not see the end of the stroke, and would mix this pointer with the next ones. */
    private fun forgetPrediction() {
        predictor = MotionEventPredictor.newInstance(parent)
    }

    /** The strokes join the dry layer and leave the wet one in the same frame. */
    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        this.strokes.handOver(strokes.keys, SystemClock.uptimeMillis())
        parent.invalidate()
        wetView?.removeFinishedStrokes(strokes.keys)
    }

    // Points

    private fun record(event: MotionEvent, index: Int) {
        rulerGuide.move(event.getX(index), event.getY(index))
        recorder.add(
            rulerGuide.xPx,
            rulerGuide.yPx,
            event.eventTime,
            event.getPressure(index),
            event.getAxisValue(MotionEvent.AXIS_TILT, index),
            event.getOrientation(index),
        )
    }

    /** The points the screen measured since the last event. */
    private fun recordHistory(event: MotionEvent, index: Int) {
        for (position in 0 until event.historySize) {
            rulerGuide.move(
                event.getHistoricalX(index, position),
                event.getHistoricalY(index, position),
            )
            recorder.add(
                rulerGuide.xPx,
                rulerGuide.yPx,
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
        rulerGuide.mark()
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
                rulerGuide.move(xPx, yPx)
                predictedInputs.addPoint(
                    recorder.pageX(rulerGuide.xPx),
                    recorder.pageY(rulerGuide.yPx),
                    t,
                )
                lastT = t
            }
        } finally {
            rulerGuide.rewind()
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
