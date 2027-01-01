package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageTheme
import kotlin.math.PI

/** An indigo. */
private const val SELECTION_COLOR = 0xFF5C6BC0.toInt()

/** The color of the loop, of the frame, and of the tint of the strokes. Lighter on dark pages. */
fun selectionColor(theme: PageTheme): Int = theme.shown(SELECTION_COLOR)

private val HANDLES = SelectionHandle.entries.toTypedArray()

/**
 * Gives the events of the stylus to the [StrokeLasso], and draws its loop and the frame of the
 * selection with its handles. Like the eraser, it does not ask for events more often than once per
 * frame. Main thread only.
 */
class StylusLasso(
    private val parent: View,
    private val session: EditorSession,
    isCovered: CoveredArea,
) {
    private val resources = parent.resources
    private val lasso =
        StrokeLasso(
            session,
            InkHitTest(),
            LassoSizes(
                SelectionFrameSizes(
                    padding = resources.getDimension(R.dimen.selection_padding),
                    minSide = resources.getDimension(R.dimen.selection_min_grab),
                    handleRadius = resources.getDimension(R.dimen.selection_handle_radius),
                    handleReach = resources.getDimension(R.dimen.selection_handle_reach),
                    turnDistance = resources.getDimension(R.dimen.selection_turn_distance),
                ),
                moveSlop = resources.getDimension(R.dimen.selection_move_slop),
                tapSlop = resources.getDimension(R.dimen.lasso_tap_slop),
            ),
            isCovered,
        )
    private val loopPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = resources.getDimension(R.dimen.lasso_stroke)
        }
    private val framePaint =
        Paint(loopPaint).apply {
            strokeCap = Paint.Cap.BUTT
            val dash = resources.getDimension(R.dimen.selection_dash)
            pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        }
    private val turnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    var theme = PageTheme.LIGHT
        set(value) {
            field = value
            setColors()
        }

    init {
        setColors()
    }

    private fun setColors() {
        val color = selectionColor(theme)
        loopPaint.color = color
        framePaint.color = color
        turnPaint.color = color
    }

    /** Used again for each frame. */
    private val path = Path()

    val isActive: Boolean
        get() = lasso.isActive

    /** See [StrokeLasso.prepare]. */
    fun prepare() = lasso.prepare()

    /** See [StrokeLasso.cancelPreparation]. */
    fun cancelPreparation() = lasso.cancelPreparation()

    /** See [StrokeLasso.isOnSelection]. */
    fun isOnSelection(xPx: Float, yPx: Float): Boolean = lasso.isOnSelection(xPx, yPx)

    /** See [StrokeLasso.isSelectionVisible]. */
    val isSelectionVisible: Boolean
        get() = lasso.isSelectionVisible

    /** See [StrokeLasso.start]. */
    fun start(event: MotionEvent, index: Int): Boolean {
        val started = lasso.start(event.getPointerId(index), event.getX(index), event.getY(index))
        parent.invalidate()
        return started
    }

    fun extend(event: MotionEvent) {
        val index = event.findPointerIndex(lasso.pointerId)
        if (index < 0) return
        addHistory(event, index)
        lasso.moveTo(event.getX(index), event.getY(index))
        parent.invalidate()
    }

    /** To call when any pointer is lifted. */
    fun finish(event: MotionEvent) {
        val index = event.actionIndex
        val pointerId = event.getPointerId(index)
        if (pointerId != lasso.pointerId) return
        // The system took the stylus for something else.
        val isCanceled = event.flags and MotionEvent.FLAG_CANCELED != 0
        if (!isCanceled) addHistory(event, index)
        lasso.lift(pointerId, event.getX(index), event.getY(index), isCanceled)
        parent.invalidate()
    }

    /** Gives up the gesture, if there is one. */
    fun cancel() {
        if (!isActive) return
        lasso.cancel()
        parent.invalidate()
    }

    private fun addHistory(event: MotionEvent, index: Int) {
        for (position in 0 until event.historySize) {
            lasso.addPoint(
                event.getHistoricalX(index, position),
                event.getHistoricalY(index, position),
            )
        }
    }

    /**
     * Draws the loop, or the frame of the selection and of each of its images. Returns the frame,
     * or null if it is not on screen.
     */
    fun draw(canvas: Canvas): SelectionFrame? {
        drawLoop(canvas)
        val frame = lasso.frame
        if (!frame.update()) return null
        drawImageFrames(canvas)
        canvas.save()
        canvas.rotate(frame.degrees, frame.pivotX, frame.pivotY)
        canvas.drawRect(frame.left, frame.top, frame.right, frame.bottom, framePaint)
        canvas.restore()
        // They would only hide the strokes that change.
        if (session.selection.selected?.isMoving != true && frame.hasHandles) {
            drawHandles(canvas, frame)
        }
        return frame
    }

    /** Images are not tinted like the strokes: a line around each one tells that it is selected. */
    private fun drawImageFrames(canvas: Canvas) {
        val selected = session.selection.selected ?: return
        if (selected.images.isEmpty()) return
        val index = session.visiblePageIndex(selected.pageId)
        val viewport = session.viewport
        val left = viewport.pageLeftPx(index)
        val top = viewport.pageTopPx(index)
        val scale = viewport.pixelsPerMm / MICROMETERS_PER_MM
        val mmScale = viewport.pixelsPerMm.toFloat()
        val size = selected.pageSize
        canvas.save()
        canvas.clipRect(left, top, left + size.widthMm * mmScale, top + size.heightMm * mmScale)
        for (saved in selected.images) {
            val image = selected.shown(saved)
            val halfWidth = (image.visibleWidth * scale / 2).toFloat()
            val halfHeight = (image.visibleHeight * scale / 2).toFloat()
            canvas.save()
            canvas.translate(
                left + (image.visibleCenterX * scale).toFloat(),
                top + (image.visibleCenterY * scale).toFloat(),
            )
            canvas.rotate((image.rotation * 180 / PI).toFloat())
            canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, loopPaint)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun drawHandles(canvas: Canvas, frame: SelectionFrame) {
        // The one that turns is full, and held by the frame.
        val x = frame.turnX
        val y = frame.turnY
        val edge = if (y < frame.top || y < frame.pivotY) frame.top else frame.bottom
        canvas.drawLine(x, edge, x, y, loopPaint)
        for (handle in HANDLES) {
            val fill = if (handle == SelectionHandle.TURN) turnPaint else handlePaint
            val handleX = frame.handleX(handle)
            val handleY = frame.handleY(handle)
            canvas.drawCircle(handleX, handleY, frame.handleRadius, fill)
            canvas.drawCircle(handleX, handleY, frame.handleRadius, loopPaint)
        }
    }

    private fun drawLoop(canvas: Canvas) {
        val index = session.visiblePageIndex((lasso.loopPage ?: return).id)
        if (index == PageLayout.NO_PAGE) return
        val loop = lasso.loop
        val scale = session.viewport.pixelsPerMm.toFloat()
        val left = session.viewport.pageLeftPx(index)
        val top = session.viewport.pageTopPx(index)
        path.rewind()
        for (point in 0 until loop.size) {
            val x = left + loop.x(point) * scale
            val y = top + loop.y(point) * scale
            if (point == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, loopPaint)
    }
}
