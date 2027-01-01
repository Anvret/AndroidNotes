package com.anvret.androidnotes

import android.app.Application
import android.app.UiModeManager
import android.util.Log
import com.anvret.androidnotes.data.backup.followAutoBackup
import com.anvret.androidnotes.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AndroidNotesApp : Application() {
    lateinit var container: AppContainer
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, scope)
        scope.launch {
            try {
                container.deviceIdStore.get()
            } catch (e: IOException) {
                // Not fatal: the first entity to need the ID tries again.
                Log.w("AndroidNotesApp", "Could not create the device ID", e)
            }
        }
        scope.launch { followThemeSetting() }
        scope.launch { scheduleAutoBackup() }
        scope.launch {
            try {
                container.trashPurge.purgeExpired()
            } catch (e: IOException) {
                // Not fatal: the next start tries again.
                Log.w("AndroidNotesApp", "Could not purge the trash", e)
            }
        }
    }

    /**
     * Keeps the background work of the automatic backup in line with its setting and its folder.
     */
    private suspend fun scheduleAutoBackup() {
        try {
            followAutoBackup(
                container.autoBackupRepository.state,
                container.backupRepository.hasFolder,
                container.autoBackupScheduler,
            )
        } catch (e: IOException) {
            // Not fatal: what was scheduled stays, and the next launch tries again.
            Log.w("AndroidNotesApp", "Could not read the automatic backup setting", e)
        }
    }

    /**
     * Gives the theme setting to Android, which switches the whole app to it. Android remembers it,
     * so the next launch has the right colors from the splash screen on, before any file is read.
     */
    private suspend fun followThemeSetting() {
        val uiModeManager = getSystemService(UiModeManager::class.java)
        try {
            container.settingsRepository.settings
                .map { it.theme }
                .distinctUntilChanged()
                .collect { uiModeManager.setApplicationNightMode(it.nightMode) }
        } catch (e: IOException) {
            // Not fatal: the app keeps the theme of its last launch.
            Log.w("AndroidNotesApp", "Could not read the theme setting", e)
        }
    }
}

private val ThemeMode.nightMode: Int
    get() =
        when (this) {
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            // For one application, "auto" removes its own mode: it follows the system again.
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }
