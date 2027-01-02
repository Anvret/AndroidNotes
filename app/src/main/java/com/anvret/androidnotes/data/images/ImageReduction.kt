package com.anvret.androidnotes.data.images

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** The longest side of an image that is kept, in pixels: more shows nothing at 400% on a page. */
internal const val MAX_IMAGE_SIDE_PX = 4000

/** The rows written at once. */
private const val BAND_ROWS = 512

/** Around the rows that are needed, so that the edges of two bands blend. */
private const val BAND_MARGIN = 4

/** Orientation 1 of EXIF: the pixels are stored as they are seen. */
internal const val UPRIGHT = 1

/** What the header of an image says. [orientation] is the one of EXIF, from 1 to 8. */
internal data class ImageInfo(
    val width: Int,
    val height: Int,
    val orientation: Int,
    /** See the function of the same name. The codec leaves it false. */
    val isProgressive: Boolean = false,
)

/** Rows [from] until [until] of the reduced image, made from these rows of the original. */
internal data class Band(val from: Int, val until: Int, val sourceTop: Int, val sourceBottom: Int)

/**
 * How to make an image upright and at most [MAX_IMAGE_SIDE_PX] long, band after band: the original
 * is never whole in memory.
 */
internal class ImageReduction(val info: ImageInfo) {
    private val longest = maxOf(info.width, info.height)
    private val scale = minOf(1.0, MAX_IMAGE_SIDE_PX.toDouble() / longest)

    /** The reduced size, before it is turned upright. */
    val width = (info.width * scale).roundToInt().coerceAtLeast(1)
    val height = (info.height * scale).roundToInt().coerceAtLeast(1)

    /** Whether the sides are swapped once upright. */
    private val isSideways = info.orientation in 5..8
    val uprightWidth = if (isSideways) height else width
    val uprightHeight = if (isSideways) width else height

    /**
     * False if the file can be kept as it is. A progressive one is written again: each tile shown
     * would need the whole image.
     */
    val isNeeded = longest > MAX_IMAGE_SIDE_PX || info.orientation != UPRIGHT || info.isProgressive

    /** Only one pixel out of this is decoded, in each direction. The rest of the way is scaled. */
    val sample = Integer.highestOneBit(maxOf(1, (1 / scale).toInt()))

    /** From the original to the reduced image. They can differ by a rounding. */
    val scaleY = height.toFloat() / info.height

    fun bands(): List<Band> =
        (0 until height step BAND_ROWS).map { from ->
            val until = minOf(from + BAND_ROWS, height)
            val margin = BAND_MARGIN * sample
            val top = floor(from / scaleY).toInt() - margin
            val bottom = ceil(until / scaleY).toInt() + margin
            // From a multiple of the sample, so that all bands decode the same pixels.
            Band(
                from,
                until,
                maxOf(0, top) / sample * sample,
                minOf(info.height, (bottom + sample - 1) / sample * sample),
            )
        }

    /**
     * The 3 x 3 matrix that turns the reduced image upright, row after row, as in
     * `android.graphics.Matrix`. An unknown orientation changes nothing.
     */
    fun uprightMatrix(): FloatArray {
        val w = width.toFloat()
        val h = height.toFloat()
        return when (info.orientation) {
            2 -> matrix(-1f, 0f, w, 0f, 1f, 0f)
            3 -> matrix(-1f, 0f, w, 0f, -1f, h)
            4 -> matrix(1f, 0f, 0f, 0f, -1f, h)
            5 -> matrix(0f, 1f, 0f, 1f, 0f, 0f)
            6 -> matrix(0f, -1f, h, 1f, 0f, 0f)
            7 -> matrix(0f, -1f, h, -1f, 0f, w)
            8 -> matrix(0f, 1f, 0f, -1f, 0f, w)
            else -> matrix(1f, 0f, 0f, 0f, 1f, 0f)
        }
    }

    private fun matrix(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) =
        floatArrayOf(a, b, c, d, e, f, 0f, 0f, 1f)
}
