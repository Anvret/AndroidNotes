package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val ENABLED = booleanPreferencesKey("autoBackupEnabled")
private val FOLDER_OFFERED = booleanPreferencesKey("autoBackupFolderOffered")
private val LAST_AT = longPreferencesKey("autoBackupLastAt")
private val LAST_RESULT = stringPreferencesKey("autoBackupLastResult")
private val LAST_ERROR = stringPreferencesKey("autoBackupLastError")

/** Keeps it in [preferences]: it stays on this device. An unknown value is read as missing. */
class DataStoreAutoBackupRepository(private val preferences: DataStore<Preferences>) :
    AutoBackupRepository {
    override val state: Flow<AutoBackupState> =
        preferences.data.map { it.toState() }.distinctUntilChanged()

    override suspend fun setEnabled(isEnabled: Boolean) {
        preferences.edit { it[ENABLED] = isEnabled }
    }

    override suspend fun setFolderOffered() {
        preferences.edit { it[FOLDER_OFFERED] = true }
    }

    override suspend fun saveLastRun(run: AutoBackupRun) {
        preferences.edit {
            it[LAST_AT] = run.at
            it[LAST_RESULT] = run.result.name
            if (run.error == null) it -= LAST_ERROR else it[LAST_ERROR] = run.error.name
        }
    }
}

private fun Preferences.toState(): AutoBackupState {
    val defaults = AutoBackupState()
    val at = this[LAST_AT]
    val result = AutoBackupResult.entries.find { it.name == this[LAST_RESULT] }
    return AutoBackupState(
        isEnabled = this[ENABLED] ?: defaults.isEnabled,
        wasFolderOffered = this[FOLDER_OFFERED] ?: defaults.wasFolderOffered,
        lastRun =
            if (at == null || result == null) null
            else
                AutoBackupRun(at, result, BackupError.entries.find { it.name == this[LAST_ERROR] }),
    )
}
