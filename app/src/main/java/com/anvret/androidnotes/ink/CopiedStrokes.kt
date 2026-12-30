package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.Stroke

/**
 * What was copied, ready to be pasted any number of times on any page of the notebook. The strokes
 * are immutable: whatever happens to the first ones changes nothing here.
 */
class CopiedStrokes
internal constructor(
    /** In drawing order. */
    private val strokes: List<Stroke>,
    /** Around their ink that shows on their page, in millimeters. */
    private val box: MmBox,
) {
    /**
     * The ink to add to a page of this [size], with its middle at ([xMm], [yMm]) or as near as it
     * can be: the copy is entirely on the page. It is made smaller only if it is larger than the
     * page, which is then of another format.
     */
    internal fun placedOn(size: PageSize, xMm: Float, yMm: Float): List<Stroke> {
        val width = box.right - box.left
        val height = box.bottom - box.top
        val scale = minOf(1f, size.widthMm / width, size.heightMm / height)
        val left = placed(xMm, width * scale, size.widthMm)
        val top = placed(yMm, height * scale, size.heightMm)
        val change = Similarity()
        change.setScale(
            scale.toDouble(),
            (box.left * MICROMETERS_PER_MM).toDouble(),
            (box.top * MICROMETERS_PER_MM).toDouble(),
        )
        change.moveBy(
            ((left - box.left) * MICROMETERS_PER_MM).toDouble(),
            ((top - box.top) * MICROMETERS_PER_MM).toDouble(),
        )
        return strokes.map { it.changedBy(change) }
    }

    private fun placed(middle: Float, length: Float, room: Float) =
        (middle - length / 2).coerceIn(0f, (room - length).coerceAtLeast(0f))
}
