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
) {
    val size: PageSize
        get() = format.size(orientation)
}
