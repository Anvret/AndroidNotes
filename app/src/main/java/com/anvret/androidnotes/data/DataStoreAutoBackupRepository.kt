package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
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
/** One line for each: `C` (complete) or `I`, a tab, the file name. */
private val OWN_BACKUPS = stringPreferencesKey("autoBackupOwnFiles")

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

    override suspend fun saveLastRun(run: AutoBackupRun?) {
        preferences.edit {
            if (run == null) {
                it -= LAST_AT
                it -= LAST_RESULT
                it -= LAST_ERROR
                return@edit
            }
            it[LAST_AT] = run.at
            it[LAST_RESULT] = run.result.name
            if (run.error == null) it -= LAST_ERROR else it[LAST_ERROR] = run.error.name
        }
    }

    override suspend fun addOwnBackup(fileName: String, isComplete: Boolean) {
        preferences.edit { it.saveOwnBackups(it.ownBackups() + (fileName to isComplete)) }
    }

    override suspend fun keepOwnBackups(fileNames: Set<String>) {
        preferences.edit {
            it.saveOwnBackups(it.ownBackups().filterKeys { name -> name in fileNames })
        }
    }
}

private fun Preferences.ownBackups(): Map<String, Boolean> =
    this[OWN_BACKUPS]
        .orEmpty()
        .lines()
        .mapNotNull { line ->
            val name = line.substringAfter('\t', "")
            val isComplete = line.substringBefore('\t') == "C"
            name.takeIf { it.isNotEmpty() }?.let { it to isComplete }
        }
        .toMap()

private fun MutablePreferences.saveOwnBackups(backups: Map<String, Boolean>) {
    if (backups.isEmpty()) {
        this -= OWN_BACKUPS
        return
    }
    // A file name has neither a tab nor a line break: the app gives them.
    this[OWN_BACKUPS] =
        backups.entries.joinToString("\n") { (name, isComplete) ->
            "${if (isComplete) "C" else "I"}\t$name"
        }
}

private fun Preferences.toState(): AutoBackupState {
    val defaults = AutoBackupState()
    val at = this[LAST_AT]
    val result = AutoBackupResult.entries.find { it.name == this[LAST_RESULT] }
    return AutoBackupState(
        isEnabled = this[ENABLED] ?: defaults.isEnabled,
        wasFolderOffered = this[FOLDER_OFFERED] ?: defaults.wasFolderOffered,
        ownBackups = ownBackups(),
        lastRun =
            if (at == null || result == null) null
            else
                AutoBackupRun(at, result, BackupError.entries.find { it.name == this[LAST_ERROR] }),
    )
}
