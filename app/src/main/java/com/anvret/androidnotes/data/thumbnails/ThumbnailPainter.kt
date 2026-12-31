package com.anvret.androidnotes.data.thumbnails

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke

/** Draws the pictures stored by [FileThumbnailRepository], which makes one call at a time. */
interface ThumbnailPainter {
    /** Changes when the same page would be drawn differently, so that it is drawn again. */
    val version: String

    /**
     * Returns the picture of [page] as the bytes of a WebP image. Blocks: not for the main thread.
     *
     * @param strokes in drawing order; the deleted ones are not drawn
     */
    fun draw(page: Page, strokes: List<Stroke>, theme: PageTheme): ByteArray
}
