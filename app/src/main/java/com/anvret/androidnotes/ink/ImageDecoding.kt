package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import com.anvret.androidnotes.model.ImageCrop
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.roundToInt

// None of these is for the main thread. They return null for a file that cannot be read, or when
// there is no memory for the picture: an image never stops the ink.

/** The size of the image in [file], without decoding it. */
fun imageSize(file: File): Pair<Int, Int>? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    return (options.outWidth to options.outHeight).takeIf { (w, h) -> w > 0 && h > 0 }
}

/** One pixel out of [sample] of the whole image. */
fun decodeSampled(file: File, sample: Int): Bitmap? = decoding {
    BitmapFactory.decodeFile(file.path, samplingOptions(sample))
}

/** The same for a part of the image: the rest is never in memory. */
fun decodeRegion(file: File, region: PixelRegion, sample: Int): Bitmap? = decoding {
    val decoder = BitmapRegionDecoder.newInstance(file.path)
    try {
        val area = Rect(region.left, region.top, region.right, region.bottom)
        decoder.decodeRegion(area, samplingOptions(sample))
    } finally {
        decoder.recycle()
    }
}

/** The pixels of a [region] of an image of [width] x [height] pixels, maybe fewer of them. */
class DecodedPart(val bitmap: Bitmap, val region: PixelRegion, val width: Int, val height: Int)

/**
 * Only a [part] of the image, as if the whole image had this size at most, in pixels. Never larger
 * than it is.
 */
fun decodeAtMost(file: File, part: ImageCrop, widthPx: Float, heightPx: Float): DecodedPart? {
    val (width, height) = imageSize(file) ?: return null
    val region = part.toPixels(width, height)
    val scale = minOf(1f, maxOf(widthPx / width, heightPx / height))
    val sample = Integer.highestOneBit(maxOf(1, (1 / scale).toInt()))
    val isWhole = region == PixelRegion(0, 0, width, height)
    val sampled =
        (if (isWhole) decodeSampled(file, sample) else decodeRegion(file, region, sample))
            ?: return null
    val targetWidth = ceil((region.right - region.left) * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = ceil((region.bottom - region.top) * scale).roundToInt().coerceAtLeast(1)
    val bitmap =
        if (sampled.width <= targetWidth && sampled.height <= targetHeight) sampled
        else {
            decoding {
                Bitmap.createScaledBitmap(sampled, targetWidth, targetHeight, true).also {
                    if (it !== sampled) sampled.recycle()
                }
            }
        }
    return bitmap?.let { DecodedPart(it, region, width, height) }
}

private fun samplingOptions(sample: Int) =
    BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        // Photos can have wider colors, which the page and the export do not.
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }

private inline fun decoding(decode: () -> Bitmap?): Bitmap? =
    try {
        decode()
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        // What the region decoder throws for damaged data.
        null
    } catch (_: OutOfMemoryError) {
        null
    }
