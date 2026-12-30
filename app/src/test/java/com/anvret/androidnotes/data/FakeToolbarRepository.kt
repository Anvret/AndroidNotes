package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.ToolbarPosition
import java.io.IOException

/** Keeps the position in memory, for the ViewModel tests. */
class FakeToolbarRepository(var saved: ToolbarPosition = ToolbarPosition.DEFAULT) :
    ToolbarRepository {
    /** While set, every read and write fails with it. */
    var failure: IOException? = null

    override suspend fun position(): ToolbarPosition {
        failure?.let { throw it }
        return saved
    }

    override suspend fun savePosition(position: ToolbarPosition) {
        failure?.let { throw it }
        saved = position
    }
}
