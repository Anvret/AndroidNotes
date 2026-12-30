package com.anvret.androidnotes.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.anvret.androidnotes.R

private const val NO_POINTER = -1

/** A middle gray: it shows on light and on dark paper, and over any ink. */
private const val CURSOR_COLOR = 0xFF808080.toInt()

/**
 * Gives the events of the stylus to the [StrokeEraser], and draws a circle where it erases. The
 * events come once per frame, with the points measured since the last one: unlike the ink, the
 * eraser does not ask for them earlier. Main thread only.
 */
class StylusEraser(private val parent: View, session: EditorSession) {
    private val eraser = StrokeEraser(session, InkHitTest())
    private var pointerId = NO_POINTER
    private val cursorPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = CURSOR_COLOR
            strokeWidth = parent.resources.getDimension(R.dimen.eraser_cursor_stroke)
        }

    val isErasing: Boolean
        get() = eraser.isErasing

    fun start(event: MotionEvent, index: Int) {
        if (!eraser.start(event.getX(index), event.getY(index))) return
        pointerId = event.getPointerId(index)
        parent.invalidate()
    }

    fun extend(event: MotionEvent) {
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return
        addHistory(event, index)
        eraser.addPoint(event.getX(index), event.getY(index))
        eraser.erase()
        parent.invalidate()
    }

    /** To call when any pointer is lifted. */
    fun finish(event: MotionEvent) {
        val index = event.actionIndex
        if (!isErasing || event.getPointerId(index) != pointerId) return
        // Otherwise the system took the stylus for something else.
        if (event.flags and MotionEvent.FLAG_CANCELED == 0) extend(event)
        stop()
    }

    /** Ends the gesture where it is, if there is one. */
    fun stop() {
        if (!isErasing) return
        eraser.finish()
        pointerId = NO_POINTER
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
