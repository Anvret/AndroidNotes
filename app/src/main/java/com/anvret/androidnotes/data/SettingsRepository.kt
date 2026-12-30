package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AppSettings
import kotlinx.coroutines.flow.Flow

/** The settings. Reading and writing fail with a [java.io.IOException]. */
interface SettingsRepository {
    /** The current settings, then every change. */
    val settings: Flow<AppSettings>

    /** Saves the result of [transform]. Updates run one at a time, so none is lost. */
    suspend fun update(transform: (AppSettings) -> AppSettings)
}
