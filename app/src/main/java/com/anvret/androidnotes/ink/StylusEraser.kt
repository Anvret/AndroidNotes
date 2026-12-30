package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.anvret.androidnotes.R

/** A middle gray: it shows on light and on dark paper, and over any ink. */
private const val CURSOR_COLOR = 0xFF808080.toInt()

/**
 * Gives the events of the stylus to the [StrokeEraser], and draws a circle where it erases. The
 * events come once per frame, with the points measured since the last one: unlike the ink, the
 * eraser does not ask for them earlier. Main thread only.
 */
class StylusEraser(private val parent: View, session: EditorSession) {
    private val eraser = StrokeEraser(session, InkHitTest())
    private val cursorPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = CURSOR_COLOR
            strokeWidth = parent.resources.getDimension(R.dimen.eraser_cursor_stroke)
        }

    val isErasing: Boolean
        get() = eraser.isErasing

    /** See [StrokeEraser.prepare]. */
    fun prepare() = eraser.prepare()

    /** See [StrokeEraser.cancelPreparation]. */
    fun cancelPreparation() = eraser.cancelPreparation()

    /** See [StrokeEraser.start]. */
    fun start(event: MotionEvent, index: Int, slopPx: Float) {
        eraser.start(event.getPointerId(index), event.getX(index), event.getY(index), slopPx)
        parent.invalidate()
    }

    fun extend(event: MotionEvent) {
        val index = event.findPointerIndex(eraser.pointerId)
        if (index < 0) return
        addHistory(event, index)
        eraser.addPoint(event.getX(index), event.getY(index))
        eraser.erase()
        parent.invalidate()
    }

    /** To call when any pointer is lifted. */
    fun finish(event: MotionEvent) {
        val index = event.actionIndex
        val pointerId = event.getPointerId(index)
        if (pointerId != eraser.pointerId) return
        // The system took the stylus for something else.
        val isCanceled = event.flags and MotionEvent.FLAG_CANCELED != 0
        if (!isCanceled) addHistory(event, index)
        eraser.lift(pointerId, event.getX(index), event.getY(index), isCanceled)
        parent.invalidate()
    }

    /** Ends the gesture where it is, if there is one. */
    fun stop() {
        if (!isErasing) return
        eraser.finish()
        parent.invalidate()
    }

    private fun addHistory(event: MotionEvent, index: Int) {
        for (position in 0 until event.historySize) {
            eraser.addPoint(
                event.getHistoricalX(index, position),
                event.getHistoricalY(index, position),
            )
        }
    }

    fun drawCursor(canvas: Canvas) {
        if (isErasing) canvas.drawCircle(eraser.xPx, eraser.yPx, eraser.radiusPx, cursorPaint)
    }
}
