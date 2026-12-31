package com.anvret.androidnotes.model

import java.util.UUID

/** The metadata of a page; its strokes are in its page file. Timestamps are epoch milliseconds. */
data class Page(
    val id: UUID,
    val notebookId: UUID,
    /** The place of the page in its notebook. */
    val orderKey: FractionalIndex,
    val format: PageFormat,
    val orientation: PageOrientation,
    val background: PageBackground,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val deviceId: UUID,
    /** The truth: [format] and [orientation] only say how it was chosen. See [withFormat]. */
    val size: PageSize = format.size(orientation),
    /** The imported PDF page or image under the ink, or null for a page of the app. */
    val source: PageSource? = null,
) {
    /** Changes the size too, unlike `copy`. */
    fun withFormat(format: PageFormat, orientation: PageOrientation = this.orientation): Page =
        copy(format = format, orientation = orientation, size = format.size(orientation))
}
