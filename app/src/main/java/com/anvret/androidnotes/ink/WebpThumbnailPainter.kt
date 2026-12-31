package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.data.thumbnails.DrawnThumbnail
import com.anvret.androidnotes.data.thumbnails.ThumbnailPainter
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** To increase when [PageRenderer] or [PageTheme] draws the same page differently. */
private const val LOOK_VERSION = 2

/** Sharp on a notebook cover, and about 1 MB in memory. */
private const val LONG_SIDE_PX = 600
private const val QUALITY = 90

/** Draws thumbnails with a [PageRenderer]. Not thread-safe: one call at a time. */
class WebpThumbnailPainter(colors: PageColors) : ThumbnailPainter {
    private val renderers = PageTheme.entries.associateWith { PageRenderer(colors, it) }
    private val imageRenderers = PageTheme.entries.associateWith(::ImageRenderer)

    override val version = "$LOOK_VERSION $LONG_SIDE_PX $QUALITY ${colors.paper} ${colors.pattern}"

    override fun draw(
        page: Page,
        images: List<ImageFile>,
        strokes: List<Stroke>,
        theme: PageTheme,
    ): DrawnThumbnail {
        val size = page.size
        val pixelsPerMm = LONG_SIDE_PX / maxOf(size.widthMm, size.heightMm)
        val bitmap =
            Bitmap.createBitmap(
                (size.widthMm * pixelsPerMm).roundToInt(),
                (size.heightMm * pixelsPerMm).roundToInt(),
                Bitmap.Config.ARGB_8888,
            )
        var isComplete = true
        try {
            renderers.getValue(theme).draw(Canvas(bitmap), page, strokes, pixelsPerMm) {
                isComplete =
                    drawImages(it, page, images, imageRenderers.getValue(theme), pixelsPerMm)
            }
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, output)) {
                "Could not encode the thumbnail"
            }
            return DrawnThumbnail(output.toByteArray(), isComplete)
        } finally {
            // Gives the memory back now rather than at the next garbage collection.
            bitmap.recycle()
        }
    }

    /** One at a time in memory. Returns false if one of them could not be drawn. */
    private fun drawImages(
        canvas: Canvas,
        page: Page,
        images: List<ImageFile>,
        renderer: ImageRenderer,
        pixelsPerMm: Float,
    ): Boolean {
        var isComplete = true
        for ((image, file) in images.map { it.image to it.file }) {
            val scale = pixelsPerMm / MICROMETERS_PER_MM
            // Without what is cut off, which can be far larger than the page.
            val part = image.partIn(page.size.toBox()) ?: continue
            val picture = file?.let {
                decodeAtMost(it, part, image.width * scale, image.height * scale)
            }
            if (picture == null) isComplete = false
            renderer.draw(canvas, image, picture)
            picture?.bitmap?.recycle()
        }
        return isComplete
    }
}
