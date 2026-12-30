package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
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

    override val version = "$LOOK_VERSION $LONG_SIDE_PX $QUALITY ${colors.paper} ${colors.pattern}"

    override fun draw(page: Page, strokes: List<Stroke>, theme: PageTheme): ByteArray {
        val size = page.size
        val pixelsPerMm = LONG_SIDE_PX / maxOf(size.widthMm, size.heightMm)
        val bitmap =
            Bitmap.createBitmap(
                (size.widthMm * pixelsPerMm).roundToInt(),
                (size.heightMm * pixelsPerMm).roundToInt(),
                Bitmap.Config.ARGB_8888,
            )
        try {
            renderers.getValue(theme).draw(Canvas(bitmap), page, strokes, pixelsPerMm)
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, output)) {
                "Could not encode the thumbnail"
            }
            return output.toByteArray()
        } finally {
            // Gives the memory back now rather than at the next garbage collection.
            bitmap.recycle()
        }
    }
}
