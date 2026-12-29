package com.anvret.androidnotes.prototype

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import android.hardware.HardwareBuffer
import android.os.Build
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.MotionPredictor
import android.view.VelocityTracker
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.anvret.androidnotes.R
import kotlin.concurrent.thread

private const val PAGE_COUNT = 5
private const val PAGE_GAP_MM = 8f
private const val MM_PER_INCH = 25.4f
private const val READOUT_PERIOD_NANOS = 500_000_000L

/**
 * Throwaway canvas for the checks of ADR 0003: dry strokes are drawn by this view, wet strokes by
 * the [InProgressStrokesView] exactly on top of it. The stylus draws, a finger scrolls.
 */
class InkPrototypeView(context: Context) :
    FrameLayout(context), InProgressStrokesFinishedListener {

    var usePrediction = true
    var tool = PrototypeTool.PEN

    var useMask = true
        set(value) {
            field = value
            maskOutdated = true
        }

    /** 1 shows the page at its real size, if the screen reports its true density. */
    var zoom = 1f
        set(value) {
            if (value == field) return
            stopScroll()
            val centerXMm = (width / 2f - pageLeft()) / pixelsPerMm
            val centerYMm = (height / 2f + scrollYPx) / pixelsPerMm
            field = value
            scrollTo(centerXMm * pixelsPerMm - width / 2f, centerYMm * pixelsPerMm - height / 2f)
        }

    /** Receives the three lines of measures. Called on the main thread. */
    var onReadout: (String) -> Unit = {}

    private class WetStroke(val page: PrototypePage, val tool: PrototypeTool)

    private var pages = emptyPages()
    private val renderer = CanvasStrokeRenderer.create()
    private val wetView = InProgressStrokesView(context)
    private val predictor = MotionEventPredictor.newInstance(this)
    private val pageToView = Matrix()
    private val viewToPage = Matrix()

    /** Strokes started and not yet handed over to the dry layer. */
    private val wetStrokes = mutableMapOf<InProgressStrokeId, WetStroke>()
    private var currentStroke: InProgressStrokeId? = null

    private val panelBounds = RectF()
    private var maskOutdated = true

    private var scrollXPx = 0f
    private var scrollYPx = 0f
    private var fingerId = MotionEvent.INVALID_POINTER_ID
    private var lastFingerX = 0f
    private var lastFingerY = 0f
    private var velocityTracker: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var scrolling = false
    private var scrollStartNanos = 0L
    private var scrollEndNanos = 0L

    private val frameStats = FrameStats()
    private var lastReadoutNanos = 0L
    private var recordMillis = 0.0
    private var penUpNanos = 0L
    private var handoffMillis = 0L
    private var systemPrediction: Boolean? = null

    private val pixelsPerMm: Float
        get() = resources.displayMetrics.xdpi / MM_PER_INCH * zoom

    init {
        setWillNotDraw(false)
        addView(wetView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        wetView.addFinishedStrokesListener(this)
        // Otherwise the first stroke pays for the initialization.
        wetView.eagerInit()
    }

    fun setPanelBounds(left: Float, top: Float, right: Float, bottom: Float) {
        panelBounds.set(left, top, right, bottom)
        maskOutdated = true
    }

    fun clear() {
        stopScroll()
        showPages(emptyPages())
    }

    fun generate(onDone: () -> Unit) {
        thread(name = "stroke-generator") {
            val generated = List(PAGE_COUNT) { generatePage(seed = it) }
            post {
                stopScroll()
                showPages(generated)
                onDone()
            }
        }
    }

    /** Every frame of the window. Only those of a scroll are counted. */
    fun onFrameMetrics(metrics: FrameMetrics) {
        val vsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        // Metrics arrive after the frame, so the scroll may be over by now.
        if (scrollStartNanos == 0L || vsync < scrollStartNanos) return
        if (!scrolling && vsync > scrollEndNanos) return
        frameStats.add(
            vsyncNanos = vsync,
            durationNanos = metrics.getMetric(FrameMetrics.TOTAL_DURATION),
            deadlineNanos = metrics.getMetric(FrameMetrics.DEADLINE),
        )
        if (!scrolling || vsync - lastReadoutNanos > READOUT_PERIOD_NANOS) {
            lastReadoutNanos = vsync
            publishReadout()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { publishReadout() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scrollTo(scrollXPx, scrollYPx)
    }

    // Dry layer

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX.toFloat(), scroller.currY.toFloat())
        } else if (scrolling && fingerId == MotionEvent.INVALID_POINTER_ID) {
            endScroll()
        }

        val start = System.nanoTime()
        var recorded = false
        // Pages off screen too: a scroll must not pay for the first recording of a page.
        for (page in pages) recorded = page.record(renderer, pixelsPerMm) || recorded
        if (recorded) {
            recordMillis = (System.nanoTime() - start) / 1e6
            post { publishReadout() }
        }

        for ((index, page) in pages.withIndex()) {
            val top = pageTop(index)
            if (top > height || top + PAGE_HEIGHT_MM * pixelsPerMm < 0) continue
            canvas.save()
            canvas.translate(pageLeft(), top)
            page.draw(canvas)
            canvas.restore()
        }

        // Draw at every vsync while scrolling, even if the finger pauses: a gap between two frames
        // is then always a missed frame.
        if (scrolling) postInvalidateOnAnimation()
    }

    /** Pen up: the strokes join the dry layer and leave the wet one in the same frame. */
    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        handoffMillis = (System.nanoTime() - penUpNanos) / 1_000_000
        for ((id, stroke) in strokes) {
            // Unknown if the pages were cleared in the meantime.
            val wetStroke = wetStrokes.remove(id) ?: continue
            wetStroke.page.add(wetStroke.tool, stroke)
        }
        invalidate()
        wetView.removeFinishedStrokes(strokes.keys)
    }

    // Input

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val isStylus = event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS
        val isFinger = event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_FINGER
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent.requestDisallowInterceptTouchEvent(true)
        }
        if (isStylus) onStylusEvent(event)
        if (isFinger && currentStroke == null) onFingerEvent(event)
        return true
    }

    private fun onStylusEvent(event: MotionEvent) {
        val pointerId = event.getPointerId(event.actionIndex)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            startStroke(event, pointerId)
            return
        }
        val strokeId = currentStroke ?: return
        predictor.record(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val prediction = if (usePrediction) predictor.predict() else null
                try {
                    wetView.addToStroke(event, pointerId, strokeId, prediction)
                } finally {
                    prediction?.recycle()
                }
            }
            MotionEvent.ACTION_UP -> {
                currentStroke = null
                if (event.flags and MotionEvent.FLAG_CANCELED != 0) {
                    cancelStroke(strokeId, event)
                } else {
                    penUpNanos = System.nanoTime()
                    wetView.finishStroke(event, pointerId, strokeId)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                currentStroke = null
                cancelStroke(strokeId, event)
            }
        }
    }

    private fun startStroke(event: MotionEvent, pointerId: Int) {
        currentStroke?.let { cancelStroke(it, event) }
        currentStroke = null
        stopScroll()
        val pageIndex = pageIndexAt(event.x, event.y) ?: return
        requestUnbufferedDispatch(event)
        predictor.record(event)
        if (systemPrediction == null) {
            systemPrediction =
                MotionPredictor(context).isPredictionAvailable(event.deviceId, event.source)
        }
        if (maskOutdated) updateMask()

        pageToView.setScale(pixelsPerMm, pixelsPerMm)
        pageToView.postTranslate(pageLeft(), pageTop(pageIndex))
        pageToView.invert(viewToPage)
        val strokeId = wetView.startStroke(event, pointerId, tool.brush, viewToPage)
        wetStrokes[strokeId] = WetStroke(pages[pageIndex], tool)
        currentStroke = strokeId
    }

    private fun cancelStroke(strokeId: InProgressStrokeId, event: MotionEvent) {
        wetStrokes.remove(strokeId)
        wetView.cancelStroke(strokeId, event)
    }

    private fun onFingerEvent(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopScroll()
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                followFinger(event, index = 0)
            }
            MotionEvent.ACTION_MOVE -> {
                if (fingerId == MotionEvent.INVALID_POINTER_ID) return
                velocityTracker?.addMovement(event)
                val index = event.findPointerIndex(fingerId)
                if (index < 0) {
                    followFinger(event, index = 0)
                    return
                }
                val deltaX = event.getX(index) - lastFingerX
                val deltaY = event.getY(index) - lastFingerY
                followFinger(event, index)
                // Wet strokes do not follow a scroll: wait until the dry layer has them.
                if (wetStrokes.isNotEmpty()) return
                if (!scrolling) beginScroll()
                scrollTo(scrollXPx - deltaX, scrollYPx - deltaY)
            }
            MotionEvent.ACTION_UP -> {
                if (scrolling) fling()
                releaseFinger()
            }
            MotionEvent.ACTION_CANCEL -> stopScroll()
        }
    }

    private fun followFinger(event: MotionEvent, index: Int) {
        fingerId = event.getPointerId(index)
        lastFingerX = event.getX(index)
        lastFingerY = event.getY(index)
    }

    private fun releaseFinger() {
        fingerId = MotionEvent.INVALID_POINTER_ID
        velocityTracker?.recycle()
        velocityTracker = null
    }

    // Viewport

    private fun beginScroll() {
        scrolling = true
        frameStats.reset()
        scrollStartNanos = System.nanoTime()
        lastReadoutNanos = scrollStartNanos
    }

    private fun endScroll() {
        scrolling = false
        scrollEndNanos = System.nanoTime()
        post { publishReadout() }
    }

    private fun stopScroll() {
        scroller.forceFinished(true)
        releaseFinger()
        if (scrolling) endScroll()
    }

    private fun fling() {
        val tracker = velocityTracker ?: return
        tracker.computeCurrentVelocity(1_000)
        scroller.fling(
            scrollXPx.toInt(),
            scrollYPx.toInt(),
            -tracker.xVelocity.toInt(),
            -tracker.yVelocity.toInt(),
            0,
            maxScrollX().toInt(),
            0,
            maxScrollY().toInt(),
        )
        invalidate()
    }

    private fun scrollTo(x: Float, y: Float) {
        scrollXPx = x.coerceIn(0f, maxScrollX())
        scrollYPx = y.coerceIn(0f, maxScrollY())
        maskOutdated = true
        invalidate()
    }

    private fun maxScrollX() = (PAGE_WIDTH_MM * pixelsPerMm - width).coerceAtLeast(0f)

    private fun maxScrollY(): Float {
        val contentMm = PAGE_COUNT * (PAGE_HEIGHT_MM + PAGE_GAP_MM) - PAGE_GAP_MM
        return (contentMm * pixelsPerMm - height).coerceAtLeast(0f)
    }

    private fun pageLeft(): Float {
        val margin = (width - PAGE_WIDTH_MM * pixelsPerMm) / 2
        return if (margin > 0) margin else -scrollXPx
    }

    private fun pageTop(index: Int) =
        index * (PAGE_HEIGHT_MM + PAGE_GAP_MM) * pixelsPerMm - scrollYPx

    private fun pageBounds(index: Int): RectF {
        val left = pageLeft()
        val top = pageTop(index)
        return RectF(
            left,
            top,
            left + PAGE_WIDTH_MM * pixelsPerMm,
            top + PAGE_HEIGHT_MM * pixelsPerMm,
        )
    }

    private fun pageIndexAt(x: Float, y: Float): Int? =
        pages.indices.firstOrNull { pageBounds(it).contains(x, y) }

    /** Wet ink is hidden outside the pages and under the panel. */
    private fun updateMask() {
        maskOutdated = false
        if (!useMask) {
            wetView.maskPath = null
            return
        }
        // The render thread reads the path: always set a new one, never change the current one.
        val mask = rectPath(RectF(0f, 0f, width.toFloat(), height.toFloat()))
        for (index in pages.indices) mask.op(rectPath(pageBounds(index)), Path.Op.DIFFERENCE)
        mask.op(rectPath(panelBounds), Path.Op.UNION)
        wetView.maskPath = mask
    }

    private fun rectPath(rect: RectF) = Path().apply { addRect(rect, Path.Direction.CW) }

    private fun showPages(newPages: List<PrototypePage>) {
        pages = newPages
        wetStrokes.clear()
        invalidate()
    }

    private fun emptyPages() = List(PAGE_COUNT) { PrototypePage() }

    // Measures

    private fun publishReadout() {
        val scroll =
            resources.getString(
                R.string.prototype_readout_scroll,
                frameStats.framesPerSecond,
                frameStats.worstNanos / 1e6,
                frameStats.lateFrames,
                frameStats.frames,
                display?.refreshRate ?: 0f,
            )
        val dry =
            resources.getString(
                R.string.prototype_readout_dry,
                pages.sumOf { it.strokeCount },
                recordMillis,
                handoffMillis,
            )
        val device =
            resources.getString(
                R.string.prototype_readout_device,
                yesNo(FRONT_BUFFER_SUPPORTED),
                yesNo(systemPrediction),
                Build.VERSION.SDK_INT,
            )
        onReadout("$scroll\n$dry\n$device")
    }

    private fun yesNo(value: Boolean?): String =
        resources.getString(
            when (value) {
                true -> R.string.prototype_yes
                false -> R.string.prototype_no
                null -> R.string.prototype_unknown
            }
        )

    private companion object {
        /** Same request as the wet renderer of ink 1.0.0. If refused, it uses a CPU-usage flag. */
        val FRONT_BUFFER_SUPPORTED =
            HardwareBuffer.isSupported(
                1,
                1,
                HardwareBuffer.RGBA_8888,
                1,
                HardwareBuffer.USAGE_FRONT_BUFFER or
                    HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                    HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or
                    HardwareBuffer.USAGE_COMPOSER_OVERLAY,
            )
    }
}
