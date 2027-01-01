package com.anvret.androidnotes.ink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageTheme
import kotlin.math.PI
import kotlin.math.roundToInt

private const val TINT_ALPHA = 0x33

/**
 * Draws the locked images to choose from ([ImageUnlocking]): a tint, a frame and a lock on each,
 * over the ink and over the images that cover them.
 */
class LockedImages(context: Context, private val session: EditorSession) {
    private val resources = context.resources
    private val framePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = resources.getDimension(R.dimen.lasso_stroke)
        }
    private val tintPaint = Paint()
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val lock = checkNotNull(context.getDrawable(R.drawable.ic_lock)).mutate()
    private val lockHalf = resources.getDimension(R.dimen.image_lock_size) / 2
    private val discRadius = resources.getDimension(R.dimen.image_lock_disc_radius)
    private val minHalf = resources.getDimension(R.dimen.selection_min_grab) / 2

    init {
        setTheme(PageTheme.LIGHT)
    }

    fun setTheme(theme: PageTheme) {
        val color = selectionColor(theme)
        framePaint.color = color
        tintPaint.color = color
        tintPaint.alpha = TINT_ALPHA
        lock.setTint(color)
    }

    /** Nothing when no image is to be unlocked. */
    fun draw(canvas: Canvas) {
        val page = session.unlocking.page ?: return
        val index = session.visiblePageIndex(page.id)
        if (index == PageLayout.NO_PAGE) return
        val left = session.viewport.pageLeftPx(index)
        val top = session.viewport.pageTopPx(index)
        for (image in session.unlocking.images) drawImage(canvas, image, left, top)
    }

    private fun drawImage(canvas: Canvas, image: PageImage, pageLeft: Float, pageTop: Float) {
        val scale = session.viewport.pixelsPerMm / MICROMETERS_PER_MM
        // At least what a finger can hit.
        val halfWidth = maxOf((image.visibleWidth * scale / 2).toFloat(), minHalf)
        val halfHeight = maxOf((image.visibleHeight * scale / 2).toFloat(), minHalf)
        val degrees = (image.rotation * 180 / PI).toFloat()
        canvas.save()
        canvas.translate(
            pageLeft + (image.visibleCenterX * scale).toFloat(),
            pageTop + (image.visibleCenterY * scale).toFloat(),
        )
        canvas.rotate(degrees)
        canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, tintPaint)
        canvas.drawRect(-halfWidth, -halfHeight, halfWidth, halfHeight, framePaint)
        // The lock stays upright.
        canvas.rotate(-degrees)
        canvas.drawCircle(0f, 0f, discRadius, discPaint)
        canvas.drawCircle(0f, 0f, discRadius, framePaint)
        val half = lockHalf.roundToInt()
        lock.setBounds(-half, -half, half, half)
        lock.draw(canvas)
        canvas.restore()
    }
}
