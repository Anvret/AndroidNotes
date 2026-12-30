package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.ToolbarPosition

/** What the toolbar remembers. Reading and writing fail with a [java.io.IOException]. */
interface ToolbarRepository {
    /** The last saved position, or the default one. */
    suspend fun position(): ToolbarPosition

    suspend fun savePosition(position: ToolbarPosition)
}
