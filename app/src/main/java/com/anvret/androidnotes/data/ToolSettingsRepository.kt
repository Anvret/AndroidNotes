package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.ToolSettings

/**
 * The favorites and the options of the tools. Reading and writing fail with a
 * [java.io.IOException].
 */
interface ToolSettingsRepository {
    suspend fun toolSettings(): ToolSettings

    /** Saves the result of [transform]. Updates run one at a time, so none is lost. */
    suspend fun update(transform: (ToolSettings) -> ToolSettings)
}
