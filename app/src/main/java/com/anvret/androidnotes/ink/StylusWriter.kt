package com.anvret.androidnotes.ink

import android.graphics.Canvas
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
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool

/** A shorter gesture that stays in place is a tap. */
private const val TAP_MS = 200

/** A lifted stylus that is still near hovers well before. */
private const val AWAY_AFTER_MS = 500L

/**
 * Turns the events of the stylus into strokes: wet ones on screen, drawn by ink in the front
 * buffer, then finished ones in the [EditorSession].
 *
 * The real points are recorded here ([StrokeRecorder]), and ink is given those, never the events.
 * So a stroke is saved when the pen is up, without waiting for ink to hand it over. Nothing on the
 * way of a move event allocates, except inside the libraries. What happens to a stroke is decided
 * in [StrokeWriter]; here are the events, the points and ink. The eraser and the lasso have their
 * own classes, [StylusEraser] and [StylusLasso], which are given the events of their gestures. The
 * [ToolSwitch] of the session tells which one a gesture uses, from the buttons read here.
 *
 * [isCovered] tells what floats over the pages: see [SelectionFrame]. The [parent] shows the wet
 * strokes over everything it draws. Main thread only.
 */
class StylusWriter(
    private val parent: ViewGroup,
    private val session: EditorSession,
    private val dryLayer: DryLayer,
    isCovered: CoveredArea,
) : InProgressStrokesFinishedListener, WetLayer<InProgressStrokeId> {
    private var wetView: InProgressStrokesView? = null
    private var predictor = MotionEventPredictor.newInstance(parent)
    private val recorder = StrokeRecorder()

    /** Moves the points before they are recorded, and the predicted ones in the same way. */
    private val rulerGuide = RulerGuide()

    private val scribbles = ScribbleEraser(session, ::InkHitTest)
    private val strokes = StrokeWriter(session.ink, this, scribbles::onStrokeFinished)
    private val eraser = StylusEraser(parent, session)
    private val lasso = StylusLasso(parent, session, isCovered)
    private val tools = session.tools
    private val buttons = StylusButtonReader(tools)
    private val leaveIfAway = Runnable { if (buttons.mayBeAway) buttons.leave() }

    /** See [Landing.TOOL_UNLESS_TAP]. */
    private var ignoresTap = false
    private val tapSlop = parent.resources.getDimension(R.dimen.selection_drop_tap_slop)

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
    private var brushOpacity: Int? = null
    private var brushTheme = PageTheme.LIGHT

    /** How the next strokes are shown. Those already wet keep their look until they are dry. */
    var theme = PageTheme.LIGHT
        set(value) {
            field = value
            lasso.theme = value
        }

    /** Called when the stylus lands: the pages must not move under it. */
    var onLand: (() -> Unit)? = null

    /** Called when the stylus lands on a page that is read-only. */
    var onReadOnlyPage: (() -> Unit)? = null

    /**
     * Whether the stylus is down, whatever it does, even nothing: a finger that lands may be the
     * palm. From its landing to its end: lifted, cancelled, [stopGestures] or [close].
     */
    val isPenDown: Boolean
        get() = eraser.isErasing || lasso.isActive || strokes.isPenDown

    val isErasing: Boolean
        get() = eraser.isErasing

    /** See [StrokeWriter.holdsPages]. Nor must they move under the eraser or the lasso. */
    fun holdsPages(timeMs: Long): Boolean = isPenDown || strokes.holdsPages(timeMs)

    /** To call for each frame: gets the pages on screen ready for the tool that is chosen. */
    fun prepareTool() {
        if (eraser.isErasing) return
        val tool = tools.tool.value
        if (tool == Tool.ERASER) eraser.prepare() else eraser.cancelPreparation()
        if (tool == Tool.LASSO) lasso.prepare() else lasso.cancelPreparation()
    }

    /**
     * The view goes away: the end of the gesture may never come. What was erased is saved, a move
     * of the selection is not.
     */
    fun stopGestures() {
        eraser.stop()
        eraser.cancelPreparation()
        lasso.cancel()
        lasso.cancelPreparation()
        strokes.liftPen()
        followEnd(isInterrupted = true)
        parent.removeCallbacks(leaveIfAway)
        buttons.leave()
    }

    /**
     * The user leaves the notebook, maybe with the stylus still down. What is written or erased so
     * far is saved, a move of the selection is not. The rest of the touch, even the end of the
     * stylus, must not come here. To call before the view goes away: the stroke would be cancelled
     * with it.
     */
    fun finishGestures() {
        // What is saved used the press of a button, a move given up did not.
        val isGivenUp = lasso.isActive
        eraser.stop()
        lasso.cancel()
        if (strokes.writingKey != null) {
            val timeMs = SystemClock.uptimeMillis()
            recorder.end(timeMs)
            // Ink already has all the others.
            realInputs.clear()
            save(timeMs, canBeScribble = false)
            forgetPrediction()
        }
        strokes.liftPen()
        followEnd(isInterrupted = isGivenUp)
    }

    /** Draws what follows the stylus, over the pages. */
    fun drawCursor(canvas: Canvas) = eraser.drawCursor(canvas)

    /** See [StylusLasso.draw]. */
    fun drawSelection(canvas: Canvas): SelectionFrame? = lasso.draw(canvas)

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
        strokes.liftPen()
        val view = wetView ?: return
        wetView = null
        parent.removeCallbacks(replaceIfStuck)
        view.clearFinishedStrokesListeners()
        parent.removeView(view)
        if (strokes.writingKey != null) forgetPrediction()
        strokes.onWetLayerGone()
        followEnd(isInterrupted = true)
    }

    /**
     * To call with every event. [isIgnored] if its pointer landed on what floats over the pages.
     */
    fun onTouchEvent(event: MotionEvent, isIgnored: Boolean) {
        readButtons(event)
        followGesture(event, isIgnored)
        val isInterrupted =
            event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.flags and MotionEvent.FLAG_CANCELED != 0
        followEnd(isInterrupted)
    }

    /** To call with the events that are not touches: a button is pressed, or the stylus hovers. */
    fun onGenericMotionEvent(event: MotionEvent) = readButtons(event)

    private fun readButtons(event: MotionEvent) {
        val action = event.actionMasked
        val isUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
        for (index in 0 until event.pointerCount) {
            val isLifted = isUp && index == event.actionIndex
            val wasLifted = buttons.mayBeAway
            val isStylus =
                buttons.read(
                    action,
                    event.buttonState,
                    event.getToolType(index),
                    isLifted,
                    event.getX(index),
                    event.getY(index),
                    event.eventTime,
                )
            if (!isStylus) continue
            if (wasLifted) parent.removeCallbacks(leaveIfAway)
            if (buttons.mayBeAway) parent.postDelayed(leaveIfAway, AWAY_AFTER_MS)
            return
        }
    }

    private val isInGesture: Boolean
        get() = eraser.isErasing || lasso.isActive || strokes.writingKey != null

    /** The buttons can change the tool again once nothing is in progress. */
    private fun followEnd(isInterrupted: Boolean) {
        if (!isInGesture) tools.endGesture(isInterrupted)
    }

    private fun followGesture(event: MotionEvent, isIgnored: Boolean) {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                // The end of the last stroke never came.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    cancelStroke(event.eventTime)
                    strokes.liftPen()
                    eraser.stop()
                    lasso.cancel()
                    followEnd(isInterrupted = true)
                }
                val isStylus = StylusButtons.isStylus(event.getToolType(index))
                if (isStylus) strokes.landPen(event.getPointerId(index))
                val isBusy = eraser.isErasing || lasso.isActive
                if (strokes.canStart(isStylus, isIgnored) && !isBusy) start(event, index)
            }
            MotionEvent.ACTION_MOVE ->
                when {
                    eraser.isErasing -> eraser.extend(event)
                    lasso.isActive -> lasso.extend(event)
                    else -> extend(event)
                }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP -> {
                strokes.liftPen(event.getPointerId(index))
                eraser.finish(event)
                lasso.finish(event)
                if (event.getPointerId(index) != strokes.writingPointerId) return
                predictor.record(event)
                // The system took the stylus for something else.
                if (event.flags and MotionEvent.FLAG_CANCELED != 0) cancelStroke(event.eventTime)
                else finish(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                eraser.stop()
                lasso.cancel()
                cancelStroke(event.eventTime)
                strokes.liftPen()
            }
        }
    }

    private fun start(event: MotionEvent, index: Int) {
        val landing =
            session.land(
                lasso.isOnSelection(event.getX(index), event.getY(index)),
                lasso.isSelectionVisible,
            )
        ignoresTap = landing == Landing.TOOL_UNLESS_TAP
        onLand?.invoke()
        val tool = tools.tool.value
        when (tool) {
            Tool.ERASER -> startErasing(event, index)
            Tool.LASSO -> if (!lasso.start(event, index)) onReadOnlyPage?.invoke()
            else -> startWriting(event, index, tool.strokeTool ?: return)
        }
        if (isInGesture) tools.startGesture()
    }

    private fun startWriting(event: MotionEvent, index: Int, tool: StrokeTool) {
        val wetView = wetView ?: return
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
        if (!isDrawn) return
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
                brush(tool, settings.color, settings.width, settings.opacity),
                pageToView,
            )
        strokes.start(
            id,
            event.getPointerId(index),
            target,
            tool,
            settings.color,
            settings.width,
            settings.opacity,
        )
    }

    private fun startErasing(event: MotionEvent, index: Int) {
        val pageIndex = session.viewport.pageAt(event.getX(index), event.getY(index))
        val page = session.pages.getOrNull(pageIndex)
        // It can still go on to another page.
        if (page != null && session.ink.target(page) == null) onReadOnlyPage?.invoke()
        eraser.start(event, index, slopPx = if (ignoresTap) tapSlop else 0f)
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
        predict(pointerId, event.getX(index), event.getY(index))
        wetView?.addToStroke(realInputs, strokeId, predictedInputs)
    }

    private fun finish(event: MotionEvent) {
        val index = event.actionIndex
        val first = recorder.size
        recordHistory(event, index)
        fillRealInputs(first)
        record(event, index)
        save(event.eventTime, canBeScribble = !rulerGuide.isGuided)
    }

    /** The stroke is complete in the [recorder]. The points before the last are [realInputs]. */
    private fun save(timeMs: Long, canBeScribble: Boolean) {
        if (ignoresTap && recorder.isTap(tapSlop, TAP_MS)) {
            cancelStroke(timeMs)
            return
        }
        val stroke = strokes.finish(recorder.toPoints(), timeMs, canBeScribble)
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

    private fun cancelStroke(timeMs: Long) {
        if (strokes.writingKey == null) return
        strokes.cancel(timeMs)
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

    /** Only shown, never recorded. Goes on from the last real point, at [fromXPx], [fromYPx]. */
    private fun predict(pointerId: Int, fromXPx: Float, fromYPx: Float) {
        predictedInputs.clear()
        val share = recorder.predictionShare()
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
                rulerGuide.move(
                    fromXPx + (xPx - fromXPx) * share,
                    fromYPx + (yPx - fromYPx) * share,
                )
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

    private fun brush(tool: StrokeTool, color: Int, width: Int, opacity: Int?): Brush {
        val last = brush
        if (
            last != null &&
                tool == brushTool &&
                color == brushColor &&
                width == brushWidth &&
                opacity == brushOpacity &&
                theme == brushTheme
        ) {
            return last
        }
        brushTool = tool
        brushColor = color
        brushWidth = width
        brushOpacity = opacity
        brushTheme = theme
        return inkBrush(tool, color, width, opacity, theme).also { brush = it }
    }
}
