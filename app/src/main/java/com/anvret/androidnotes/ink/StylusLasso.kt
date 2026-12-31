package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.anvret.androidnotes.R

/** An indigo between those of the light and of the dark theme: it shows on both papers. */
const val SELECTION_COLOR = 0xFF5C6BC0.toInt()

/**
 * Gives the events of the stylus to the [StrokeLasso], and draws its loop and the frame of the
 * selection. Like the eraser, it does not ask for events more often than once per frame. Main
 * thread only.
 */
class StylusLasso(private val parent: View, private val session: EditorSession) {
    private val resources = parent.resources
    private val lasso =
        StrokeLasso(
            session,
            InkHitTest(),
            LassoSizes(
                framePadding = resources.getDimension(R.dimen.selection_padding),
                minGrab = resources.getDimension(R.dimen.selection_min_grab),
                moveSlop = resources.getDimension(R.dimen.selection_move_slop),
                tapSlop = resources.getDimension(R.dimen.lasso_tap_slop),
            ),
        )
    private val loopPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = SELECTION_COLOR
            strokeWidth = resources.getDimension(R.dimen.lasso_stroke)
        }
    private val framePaint =
        Paint(loopPaint).apply {
            strokeCap = Paint.Cap.BUTT
            val dash = resources.getDimension(R.dimen.selection_dash)
            pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        }

    /** Used again for each frame. */
    private val path = Path()

    val isActive: Boolean
        get() = lasso.isActive

    /** See [StrokeLasso.prepare]. */
    fun prepare() = lasso.prepare()

    /** See [StrokeLasso.cancelPreparation]. */
    fun cancelPreparation() = lasso.cancelPreparation()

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

    /** Draws the loop or the frame. Returns the frame, or null if it is not on screen. */
    fun draw(canvas: Canvas): SelectionFrame? {
        drawLoop(canvas)
        val frame = lasso.frame
        if (!frame.update()) return null
        canvas.drawRect(frame.left, frame.top, frame.right, frame.bottom, framePaint)
        return frame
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
