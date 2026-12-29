package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.ToolSettings
import java.io.IOException

/** Keeps the tools in memory, for the ViewModel tests. */
class FakeToolSettingsRepository(var saved: ToolSettings = ToolSettings()) :
    ToolSettingsRepository {
    /** While set, every read and write fails with it. */
    var failure: IOException? = null

    override suspend fun toolSettings(): ToolSettings {
        failure?.let { throw it }
        return saved
    }

    override suspend fun update(transform: (ToolSettings) -> ToolSettings) {
        failure?.let { throw it }
        saved = transform(saved)
    }
}
