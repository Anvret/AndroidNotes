package com.anvret.androidnotes.data.images

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import androidx.core.net.toUri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private const val JPEG_QUALITY = 92
private const val PNG_QUALITY = 100

/** The size at which a file is decoded to check it, in pixels. */
private const val CHECK_SIDE_PX = 256

/** Reads the file of another app, or of the cloud, that the user picked. */
internal class ContentImageSource(private val resolver: ContentResolver) : ImageSource {
    override fun open(uri: String) = resolver.openInputStream(uri.toUri())
}

internal object AndroidImageCodec : ImageCodec {
    override fun info(file: File): ImageInfo? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return ImageInfo(options.outWidth, options.outHeight, orientation(file))
    }

    /** Damaged EXIF data does not prevent from showing the image. */
    private fun orientation(file: File): Int =
        try {
            ExifInterface(file.path)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, UPRIGHT)
                .takeIf { it in 1..8 } ?: UPRIGHT
        } catch (_: IOException) {
            UPRIGHT
        }

    /** Unlike [BitmapFactory], [ImageDecoder] fails when the end of the file is missing. */
    override fun isComplete(file: File): Boolean =
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = maxOf(info.size.width, info.size.height)
                    decoder.setTargetSampleSize(maxOf(1, longest / CHECK_SIDE_PX))
                }
                .recycle()
            true
        } catch (_: IOException) {
            false
        }

    override fun reduce(
        file: File,
        type: ImageType,
        reduction: ImageReduction,
        target: File,
        onBand: () -> Unit,
    ): Boolean {
        val result =
            Bitmap.createBitmap(
                reduction.uprightWidth,
                reduction.uprightHeight,
                Bitmap.Config.ARGB_8888,
            )
        try {
            if (!draw(file, reduction, Canvas(result), onBand)) return false
            onBand()
            if (type == ImageType.JPEG) result.setHasAlpha(false)
            val format =
                if (type == ImageType.JPEG) Bitmap.CompressFormat.JPEG
                else Bitmap.CompressFormat.PNG
            val quality = if (type == ImageType.JPEG) JPEG_QUALITY else PNG_QUALITY
            FileOutputStream(target).use {
                if (!result.compress(format, quality, it)) throw IOException("Not written")
            }
            return true
        } finally {
            result.recycle()
        }
    }

    private fun draw(
        file: File,
        reduction: ImageReduction,
        canvas: Canvas,
        onBand: () -> Unit,
    ): Boolean {
        val decoder =
            try {
                BitmapRegionDecoder.newInstance(file.path)
            } catch (_: IOException) {
                return false
            }
        try {
            canvas.concat(Matrix().apply { setValues(reduction.uprightMatrix()) })
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val options =
                BitmapFactory.Options().apply {
                    inSampleSize = reduction.sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                }
            val width = reduction.width.toFloat()
            for (band in reduction.bands()) {
                onBand()
                val source = Rect(0, band.sourceTop, reduction.info.width, band.sourceBottom)
                val bitmap = decoder.decodeRegion(source, options) ?: return false
                val place =
                    RectF(
                        0f,
                        band.sourceTop * reduction.scaleY,
                        width,
                        band.sourceBottom * reduction.scaleY,
                    )
                canvas.save()
                canvas.clipRect(0f, band.from.toFloat(), width, band.until.toFloat())
                canvas.drawBitmap(bitmap, null, place, paint)
                canvas.restore()
                bitmap.recycle()
            }
            return true
        } catch (_: IllegalArgumentException) {
            // What the decoder throws for damaged data.
            return false
        } finally {
            decoder.recycle()
        }
    }
}
