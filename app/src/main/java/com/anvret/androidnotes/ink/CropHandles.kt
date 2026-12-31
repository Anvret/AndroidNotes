package com.anvret.androidnotes.ink

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageTheme

/** What is cut off is seen through this. */
private const val SHADE_COLOR = 0x99000000.toInt()

private val HANDLES = CropHandle.entries.toTypedArray()

/** Draws the [frame] of the crop being chosen: a shade over what is cut off, and the handles. */
class CropHandles(resources: Resources, session: EditorSession) {
    val frame =
        CropFrame(
            session,
            handleRadius = resources.getDimension(R.dimen.image_handle_radius),
            handleReach = resources.getDimension(R.dimen.image_handle_reach),
        )
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.getDimension(R.dimen.lasso_stroke)
        }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadePaint = Paint().apply { color = SHADE_COLOR }

    init {
        setTheme(PageTheme.LIGHT)
    }

    fun setTheme(theme: PageTheme) {
        linePaint.color = selectionColor(theme)
    }

    /** Nothing when no image is being cropped. */
    fun draw(canvas: Canvas) {
        if (!frame.update()) return
        val (halfWidth, halfHeight) = frame.halfWidth to frame.halfHeight
        canvas.save()
        canvas.translate(frame.centerX, frame.centerY)
        canvas.rotate(frame.degrees)
        canvas.drawRect(-halfWidth, -halfHeight, halfWidth, frame.top, shadePaint)
        canvas.drawRect(-halfWidth, frame.bottom, halfWidth, halfHeight, shadePaint)
        canvas.drawRect(-halfWidth, frame.top, frame.left, frame.bottom, shadePaint)
        canvas.drawRect(frame.right, frame.top, halfWidth, frame.bottom, shadePaint)
        canvas.drawRect(frame.left, frame.top, frame.right, frame.bottom, linePaint)
        canvas.restore()
        for (handle in HANDLES) {
            if (!frame.isShown(handle)) continue
            val x = frame.handleX(handle)
            val y = frame.handleY(handle)
            canvas.drawCircle(x, y, frame.handleRadius, handlePaint)
            canvas.drawCircle(x, y, frame.handleRadius, linePaint)
        }
    }
}
