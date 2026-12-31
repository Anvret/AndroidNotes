package com.anvret.androidnotes.ink

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import com.anvret.androidnotes.R

/** ARGB colors of the ruler. */
data class RulerColors(val body: Int, val border: Int, val marks: Int, val handles: Int)

private const val LONG_MARK_MM = 2.6f
private const val MIDDLE_MARK_MM = 2f
private const val SHORT_MARK_MM = 1.3f

private const val MM_PER_CM = 10
private const val FLOATS_PER_LINE = 4
private const val MARK_COUNT = Ruler.MAX_LENGTH_MM.toInt() + 1

/** The height of a digit, as a share of the size of the text. */
private const val DIGIT_HEIGHT = 0.71f

/**
 * Draws the [Ruler] of a [session] over the pages, and gives it the fingers that land on it. The
 * view draws it, so nothing recomposes when it moves. Main thread only.
 */
class RulerLayer(
    private val resources: Resources,
    private val session: EditorSession,
    private val touchSlopPx: Float,
) {
    private val ruler = session.ruler
    private val gesture = RulerGesture(ruler)

    private val lineWidth = resources.getDimension(R.dimen.border_width)
    private val gap = resources.getDimension(R.dimen.ruler_text_gap)
    private val longestMark = resources.getDimension(R.dimen.ruler_longest_mark)
    private val handleTouch = resources.getDimension(R.dimen.ruler_handle_touch)
    private val handleWidth = resources.getDimension(R.dimen.toolbar_grip_mark_width)
    private val handleHeight = resources.getDimension(R.dimen.toolbar_grip_mark_height)

    private var colors: RulerColors? = null
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = lineWidth
        }
    private val marksPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = resources.getDimension(R.dimen.ruler_text_size)
            textAlign = Paint.Align.CENTER
        }
    private val handlePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = handleWidth
            strokeCap = Paint.Cap.ROUND
        }

    // Used again for every frame.
    private val marks = FloatArray(MARK_COUNT * 2 * FLOATS_PER_LINE)
    private val numbers = Array(MARK_COUNT / MM_PER_CM + 1) { it.toString() }
    private var angle = -1
    private var angleText = ""

    fun setColors(colors: RulerColors) {
        this.colors = colors
        bodyPaint.color = colors.body
        borderPaint.color = colors.border
        marksPaint.color = colors.marks
        textPaint.color = colors.marks
        handlePaint.color = colors.handles
    }

    // Fingers

    /** A new touch starts, or the stylus lands: a finger already there may be the palm. */
    fun releaseFingers() = gesture.release()

    /**
     * A pointer lands. Returns whether it now belongs to the ruler. Only fingers do.
     *
     * @param isPenDown the finger may then be the palm: it has to land again to move the ruler
     */
    fun land(event: MotionEvent, index: Int, isPenDown: Boolean): Boolean {
        if (!ruler.isShown || event.getToolType(index) != MotionEvent.TOOL_TYPE_FINGER) return false
        val viewport = session.viewport
        return gesture.land(
            event.getPointerId(index),
            viewport.xMmAt(event.getX(index)),
            viewport.yMmAt(event.getY(index)),
            handlePx(viewport.pixelsPerMm.toFloat()) / viewport.pixelsPerMm,
            canHold = !isPenDown,
        )
    }

    fun lift(pointerId: Int) = gesture.lift(pointerId)

    /** The pointers moved, and the pages with them. Returns whether the ruler changed. */
    fun move(event: MotionEvent): Boolean {
        if (!ruler.isShown) {
            gesture.release()
            return false
        }
        val viewport = session.viewport
        for (index in 0 until event.pointerCount) {
            gesture.move(
                event.getPointerId(index),
                viewport.xMmAt(event.getX(index)),
                viewport.yMmAt(event.getY(index)),
            )
        }
        return gesture.apply(touchSlopPx / viewport.pixelsPerMm)
    }

    /** On a short ruler, the handles leave a third of it to move it. */
    private fun handlePx(scale: Float) = minOf(handleTouch, ruler.lengthMm.toFloat() * scale / 3)

    // Drawing

    fun draw(canvas: Canvas) {
        if (!ruler.isShown || colors == null) return
        val viewport = session.viewport
        val scale = viewport.pixelsPerMm.toFloat()
        val halfLength = ruler.lengthMm.toFloat() * scale / 2
        val halfWidth = Ruler.WIDTH_MM.toFloat() * scale / 2
        canvas.save()
        canvas.translate(viewport.xPxOf(ruler.centerXMm), viewport.yPxOf(ruler.centerYMm))
        canvas.rotate(ruler.angleDegrees.toFloat())
        canvas.drawRect(-halfLength, -halfWidth, halfLength, halfWidth, bodyPaint)
        // Inside the edge: a stroke along it must not cover the border.
        val inset = lineWidth / 2
        canvas.drawRect(
            inset - halfLength,
            inset - halfWidth,
            halfLength - inset,
            halfWidth - inset,
            borderPaint,
        )
        drawMarks(canvas, scale, halfLength, halfWidth)
        drawTexts(canvas, scale, halfLength, halfWidth)
        drawHandles(canvas, scale, halfLength, halfWidth)
        canvas.restore()
    }

    /** One mark per millimeter on both edges, from the left end. */
    private fun drawMarks(canvas: Canvas, scale: Float, halfLength: Float, halfWidth: Float) {
        var size = 0
        for (mm in 0..ruler.lengthMm.toInt()) {
            val x = mm * scale - halfLength
            val length =
                when {
                    mm % MM_PER_CM == 0 -> markLength(LONG_MARK_MM, scale)
                    mm % (MM_PER_CM / 2) == 0 -> markLength(MIDDLE_MARK_MM, scale)
                    else -> markLength(SHORT_MARK_MM, scale)
                }
            marks[size++] = x
            marks[size++] = -halfWidth
            marks[size++] = x
            marks[size++] = length - halfWidth
            marks[size++] = x
            marks[size++] = halfWidth
            marks[size++] = x
            marks[size++] = halfWidth - length
        }
        // At 50% zoom, a millimeter is only a few pixels.
        marksPaint.strokeWidth = minOf(lineWidth, scale / 3)
        canvas.drawLines(marks, 0, size, marksPaint)
    }

    /** At a high zoom the marks do not grow any more, and keep their proportions. */
    private fun markLength(mm: Float, scale: Float) = mm * minOf(scale, longestMark / LONG_MARK_MM)

    private fun drawTexts(canvas: Canvas, scale: Float, halfLength: Float, halfWidth: Float) {
        val fromEdge = markLength(LONG_MARK_MM, scale) + gap + textPaint.textSize * DIGIT_HEIGHT / 2
        // The ends stay free: a number would be cut there.
        val lastX = halfLength - textPaint.textSize
        for (cm in 1..ruler.lengthMm.toInt() / MM_PER_CM) {
            val x = cm * MM_PER_CM * scale - halfLength
            if (x > lastX) break
            drawText(canvas, numbers[cm], x, fromEdge - halfWidth)
            drawText(canvas, numbers[cm], x, halfWidth - fromEdge)
        }
        if (ruler.shownAngle != angle) {
            angle = ruler.shownAngle
            angleText = resources.getString(R.string.ruler_angle, angle)
        }
        drawText(canvas, angleText, 0f, 0f)
    }

    /** Centered on a point, and never upside down. */
    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        if (ruler.directionX < 0) canvas.rotate(180f)
        canvas.drawText(text, 0f, textPaint.textSize * DIGIT_HEIGHT / 2, textPaint)
        canvas.restore()
    }

    private fun drawHandles(canvas: Canvas, scale: Float, halfLength: Float, halfWidth: Float) {
        val x = halfLength - handlePx(scale) / 2
        // Between the two rows of numbers.
        val row = markLength(LONG_MARK_MM, scale) + 2 * gap + textPaint.textSize * DIGIT_HEIGHT
        val half = (minOf(handleHeight / 2, halfWidth - row) - handleWidth / 2).coerceAtLeast(0f)
        canvas.drawLine(-x, -half, -x, half, handlePaint)
        canvas.drawLine(x, -half, x, half, handlePaint)
    }
}
