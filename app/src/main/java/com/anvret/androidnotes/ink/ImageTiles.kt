package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.ImageCrop
import kotlin.math.ceil
import kotlin.math.floor

/** The longest side of the small picture kept of each image, in pixels. At most 1 MB. */
const val BASE_SIDE_PX = 512

/** The side of a tile of a large image, in pixels. */
private const val IMAGE_TILE_PX = 1024

/**
 * Under this many pixels, the image is one tile. A PNG can only be decoded from its top: each tile
 * costs all that is above it.
 */
private const val MAX_WHOLE_PIXELS = 4_000_000L
private const val MAX_WHOLE_SIDE_PX = 4096

private const val BYTES_PER_PIXEL = 4L

/**
 * At least this many pixels of the image for one of the screen, in each direction. So never twice
 * as many or more: up to 1.8 in all, that the graphics memory must hold.
 */
private const val MIN_DENSITY = 2 / 3f

/** A part of an image, in its own pixels. */
data class PixelRegion(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** What a fraction loses once it is a float must not add a row or a column. */
private const val PIXEL_MARGIN = 0.01

/** The pixels that show in this part of an image of [width] x [height] pixels: at least one. */
fun ImageCrop.toPixels(width: Int, height: Int): PixelRegion {
    val firstX = firstPixel(left, width)
    val firstY = firstPixel(top, height)
    return PixelRegion(
        firstX,
        firstY,
        endPixel(right, width).coerceIn(firstX + 1, width),
        endPixel(bottom, height).coerceIn(firstY + 1, height),
    )
}

private fun firstPixel(place: Float, length: Int) =
    floor(place.toDouble() * length + PIXEL_MARGIN).toInt().coerceIn(0, length - 1)

private fun endPixel(place: Float, length: Int) =
    ceil(place.toDouble() * length - PIXEL_MARGIN).toInt()

/**
 * The tiles of an image of [width] x [height] pixels, of which only one pixel out of [sample] is
 * kept in each direction, as Android decodes them. [sample] is a power of 2.
 */
class ImageLevel(val width: Int, val height: Int, val sample: Int) {
    private val isWhole =
        sampled(width).toLong() * sampled(height) <= MAX_WHOLE_PIXELS &&
            maxOf(sampled(width), sampled(height)) <= MAX_WHOLE_SIDE_PX

    /** The side of a tile in pixels of the image. */
    private val side = if (isWhole) maxOf(width, height) else IMAGE_TILE_PX * sample
    val columns = (width + side - 1) / side
    val rows = (height + side - 1) / side

    fun region(column: Int, row: Int) =
        PixelRegion(
            column * side,
            row * side,
            minOf(width, (column + 1) * side),
            minOf(height, (row + 1) * side),
        )

    fun columnsIn(part: ImageCrop): IntRange = tiles(part.left, part.right, width, columns)

    fun rowsIn(part: ImageCrop): IntRange = tiles(part.top, part.bottom, height, rows)

    private fun tiles(from: Float, to: Float, length: Int, count: Int): IntRange {
        val first = (from * length / side).toInt().coerceIn(0, count - 1)
        val last = (ceil(to * length / side).toInt() - 1).coerceIn(first, count - 1)
        return first..last
    }

    /** The memory of a tile. */
    fun bytes(region: PixelRegion): Long =
        BYTES_PER_PIXEL * sampled(region.right - region.left) * sampled(region.bottom - region.top)

    /**
     * The most memory that the tiles of a [part] of this size take, wherever it is in the image: a
     * scroll must not change the sharpness.
     */
    fun mostBytes(part: ImageCrop): Long {
        val shownColumns = mostTiles((part.right - part.left) * width, columns)
        val shownRows = mostTiles((part.bottom - part.top) * height, rows)
        val whole = bytes(PixelRegion(0, 0, width, height))
        return minOf(whole, shownColumns * shownRows * bytes(PixelRegion(0, 0, side, side)))
    }

    private fun mostTiles(length: Float, count: Int): Long =
        minOf(count, ceil(length / side).toInt() + 1).toLong()

    private fun sampled(length: Int) = (length + sample - 1) / sample
}

/** The sample of the small picture of an image, whose longest side is at most [maxSide]. */
fun sampleToFit(widthPx: Int, heightPx: Int, maxSide: Int): Int {
    var sample = 1
    while ((maxOf(widthPx, heightPx) + sample - 1) / sample > maxSide) sample *= 2
    return sample
}

/** The sample for an image of [widthPx] that is [shownWidthPx] wide on screen. */
fun sampleToShow(widthPx: Int, shownWidthPx: Float): Int {
    val most = (widthPx / (shownWidthPx * MIN_DENSITY)).toInt()
    return if (most < 1) 1 else Integer.highestOneBit(most)
}

/** An image on screen: its size in pixels, what shows of it, and how large. */
class ImageNeed(
    val width: Int,
    val height: Int,
    val part: ImageCrop,
    val shownWidthPx: Float,
)

/**
 * The sample of each image on screen so that all their tiles take at most [maxBytes]: the sharpest
 * one that is useful, then coarser for the images that take the most. From [BASE_SIDE_PX] on, the
 * small picture is enough and there is no tile.
 */
fun planSamples(needs: List<ImageNeed>, maxBytes: Long): IntArray {
    val samples = IntArray(needs.size) { sampleToShow(needs[it].width, needs[it].shownWidthPx) }
    val bytes = LongArray(needs.size) { tileBytes(needs[it], samples[it]) }
    while (bytes.sum() > maxBytes) {
        val largest = bytes.indices.maxBy { bytes[it] }
        samples[largest] *= 2
        bytes[largest] = tileBytes(needs[largest], samples[largest])
    }
    return samples
}

private fun tileBytes(need: ImageNeed, sample: Int): Long =
    if (sample >= sampleToFit(need.width, need.height, BASE_SIDE_PX)) 0
    else ImageLevel(need.width, need.height, sample).mostBytes(need.part)
