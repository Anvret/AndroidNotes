package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AppSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/** Keeps the settings in memory, for the ViewModel tests. */
class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    /** While set, every write and every new read fails with it. */
    var failure: IOException? = null

    val saved = MutableStateFlow(initial)

    override val settings: Flow<AppSettings> = saved.onStart { failIfAsked() }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        failIfAsked()
        saved.update(transform)
    }

    private fun failIfAsked() {
        failure?.let { throw it }
    }
}
