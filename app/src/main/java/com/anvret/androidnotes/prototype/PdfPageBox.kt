package com.anvret.androidnotes.prototype

import com.anvret.androidnotes.model.PageSize
import kotlin.math.max
import kotlin.math.min

/** `[a b c d e f]` of a PDF: x' = a·x + c·y + e, y' = b·x + d·y + f. */
class PdfMatrix(
    val a: Double,
    val b: Double,
    val c: Double,
    val d: Double,
    val e: Double,
    val f: Double,
) {
    fun x(x: Double, y: Double) = a * x + c * y + e

    fun y(x: Double, y: Double) = b * x + d * y + f
}

/**
 * What a viewer shows of a PDF page: the part inside the crop box, turned clockwise by [rotation].
 *
 * @param rotation 0, 90, 180 or 270
 * @param userUnit how many points one unit of the page is worth
 */
class PdfPageBox(
    val left: Double,
    val bottom: Double,
    val right: Double,
    val top: Double,
    val rotation: Int,
    val userUnit: Double,
) {
    private val mmPerUnit = userUnit * 25.4 / 72
    private val isOnItsSide = rotation % 180 != 0

    /** Of the page as it is shown, so after the rotation. */
    val sizeMm: PageSize
        get() {
            val width = ((right - left) * mmPerUnit).toFloat()
            val height = ((top - bottom) * mmPerUnit).toFloat()
            return if (isOnItsSide) PageSize(height, width) else PageSize(width, height)
        }

    /**
     * From the millimeters of the page as shown (from its top left corner, y downwards) to the
     * units of the PDF page, which know nothing of the rotation and of the crop.
     */
    fun mmToPage(): PdfMatrix {
        val k = 1 / mmPerUnit
        return when (rotation) {
            90 -> PdfMatrix(0.0, k, k, 0.0, left, bottom)
            180 -> PdfMatrix(-k, 0.0, 0.0, k, right, bottom)
            270 -> PdfMatrix(0.0, -k, -k, 0.0, right, top)
            else -> PdfMatrix(k, 0.0, 0.0, -k, left, top)
        }
    }

    companion object {
        /**
         * @param media x1, y1, x2, y2 in any order
         * @param crop the same; null when the page has none
         * @param rotate as written in the page, so possibly negative or more than a full turn
         */
        fun of(media: DoubleArray, crop: DoubleArray?, rotate: Int, userUnit: Double): PdfPageBox {
            val page = sorted(media)
            // Viewers never show what is outside the media box. An empty crop box is ignored.
            val shown =
                crop?.let(::sorted)?.let {
                    doubleArrayOf(
                        max(it[0], page[0]),
                        max(it[1], page[1]),
                        min(it[2], page[2]),
                        min(it[3], page[3]),
                    )
                }
            val box =
                if (shown != null && shown[0] < shown[2] && shown[1] < shown[3]) shown else page
            return PdfPageBox(
                box[0],
                box[1],
                box[2],
                box[3],
                if (rotate % 90 == 0) rotate.mod(360) else 0,
                if (userUnit > 0) userUnit else 1.0,
            )
        }

        private fun sorted(box: DoubleArray) =
            doubleArrayOf(
                min(box[0], box[2]),
                min(box[1], box[3]),
                max(box[0], box[2]),
                max(box[1], box[3]),
            )
    }
}
