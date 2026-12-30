package com.anvret.androidnotes.model

import java.util.UUID

/** An ordered set of pages. Timestamps are epoch milliseconds. */
data class Notebook(
    val id: UUID,
    val title: String,
    val defaultFormat: PageFormat,
    val defaultOrientation: PageOrientation,
    val defaultBackground: PageBackground,
    val createdAt: Long,
    val updatedAt: Long,
    /** When the notebook went to the trash, or null. */
    val deletedAt: Long?,
    val deviceId: UUID,
)
