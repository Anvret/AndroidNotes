package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.Stroke
import java.util.UUID

/**
 * The strokes and images that were copied, ready to be pasted any number of times on any page of
 * the notebook. They are immutable: whatever happens to the first ones changes nothing here.
 */
class CopiedStrokes
internal constructor(
    /** In drawing order. */
    private val strokes: List<Stroke>,
    /** In drawing order too. */
    private val images: List<PageImage>,
    /** Around what shows of them on their page, in millimeters. */
    private val box: MmBox,
) {
    /** What a page must be registered as a user of before it gets the [images] (ADR 0004). */
    val assets: Set<AssetHash> = images.mapTo(LinkedHashSet()) { it.assetHash }

    /** Ready for [NotebookInk.add]. */
    internal class Placed(val strokes: List<Stroke>, val images: List<PageImage>)

    /**
     * What to add to a page of this [size], with its middle at ([xMm], [yMm]) or as near as it can
     * be: the copy is entirely on the page. It is made smaller only if it is larger than the page,
     * which is then of another format.
     */
    internal fun placedOn(size: PageSize, xMm: Float, yMm: Float): Placed {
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
        return Placed(
            strokes.map { it.changedBy(change) },
            images.map { it.changedBy(change).copy(id = UUID.randomUUID()) },
        )
    }

    private fun placed(middle: Float, length: Float, room: Float) =
        (middle - length / 2).coerceIn(0f, (room - length).coerceAtLeast(0f))
}
