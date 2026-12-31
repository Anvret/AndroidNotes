package com.anvret.androidnotes.ink

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageTheme

private val HANDLES = SelectionHandle.entries.toTypedArray()

/** Draws the [frame] of the selected image and its handles, like those of the lasso. */
class ImageHandles(
    resources: Resources,
    private val session: EditorSession,
    isCovered: CoveredArea,
) {
    val frame =
        ImageFrame(
            session,
            SelectionFrameSizes(
                padding = 0f,
                minSide = resources.getDimension(R.dimen.selection_min_grab),
                handleRadius = resources.getDimension(R.dimen.image_handle_radius),
                handleReach = resources.getDimension(R.dimen.image_handle_reach),
                turnDistance = resources.getDimension(R.dimen.selection_turn_distance),
            ),
            isCovered,
        )
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.getDimension(R.dimen.lasso_stroke)
        }
    private val framePaint =
        Paint(linePaint).apply {
            val dash = resources.getDimension(R.dimen.selection_dash)
            pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        }
    private val turnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    init {
        setTheme(PageTheme.LIGHT)
    }

    fun setTheme(theme: PageTheme) {
        val color = selectionColor(theme)
        linePaint.color = color
        framePaint.color = color
        turnPaint.color = color
    }

    fun draw(canvas: Canvas) {
        val selected = session.images.selected ?: return
        // Then the crop has its own handles.
        if (session.images.crop != null) return
        if (!frame.update()) return
        canvas.save()
        canvas.translate(frame.centerX, frame.centerY)
        canvas.rotate(frame.degrees)
        val (x, y) = frame.halfWidth to frame.halfHeight
        canvas.drawRect(-x, -y, x, y, framePaint)
        canvas.restore()
        // During a change, they would only hide the image.
        if (selected.isChanging || !frame.hasHandles) return
        val turn = SelectionHandle.TURN
        canvas.drawLine(
            frame.turnEdgeX,
            frame.turnEdgeY,
            frame.handleX(turn),
            frame.handleY(turn),
            linePaint,
        )
        for (handle in HANDLES) {
            val fill = if (handle == turn) turnPaint else handlePaint
            canvas.drawCircle(
                frame.handleX(handle),
                frame.handleY(handle),
                frame.handleRadius,
                fill,
            )
            canvas.drawCircle(
                frame.handleX(handle),
                frame.handleY(handle),
                frame.handleRadius,
                linePaint,
            )
        }
    }
}
