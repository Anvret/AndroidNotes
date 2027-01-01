package com.anvret.androidnotes.data.thumbnails

import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke

/**
 * A picture as the bytes of a WebP image. It is not [isComplete] if an image of the page is missing
 * or could not be decoded this time.
 */
class DrawnThumbnail(val webp: ByteArray, val isComplete: Boolean)

/** Draws the pictures stored by [FileThumbnailRepository], which makes one call at a time. */
interface ThumbnailPainter {
    /** Changes when the same page would be drawn differently, so that it is drawn again. */
    val version: String

    /**
     * Returns the picture of [page]. Blocks: not for the main thread.
     *
     * @param images under the strokes, from the bottom to the top
     * @param strokes in drawing order; the deleted ones are not drawn
     */
    fun draw(
        page: Page,
        images: List<ImageFile>,
        strokes: List<Stroke>,
        theme: PageTheme,
    ): DrawnThumbnail
}
