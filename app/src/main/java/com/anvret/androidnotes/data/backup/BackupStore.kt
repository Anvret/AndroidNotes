package com.anvret.androidnotes.data.backup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anvret.androidnotes.data.InterruptedRestore
import com.anvret.androidnotes.data.LastBackup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val FOLDER_URI = stringPreferencesKey("backupFolder")
private val FOLDER_NAME = stringPreferencesKey("backupFolderName")
private val LAST_AT = longPreferencesKey("lastBackupAt")
private val LAST_NAME = stringPreferencesKey("lastBackupName")
private val LAST_IS_AUTOMATIC = booleanPreferencesKey("lastBackupIsAutomatic")
private val LAST_STATE = stringPreferencesKey("lastBackupState")
private val RESTORE_URI = stringPreferencesKey("restoreUri")
private val RESTORE_NAME = stringPreferencesKey("restoreName")

/** What the app remembers about its backups. */
internal data class BackupMemory(
    val folderUri: String?,
    /** As it was when the folder was chosen. */
    val folderName: String?,
    /** In this folder. */
    val lastBackup: LastBackup?,
    /** What [BackupCreator.currentState] gave just before the last backup. */
    val lastState: String?,
    val interruptedRestore: InterruptedRestore?,
)

/** Keeps it in the [preferences] of the app: it stays on this device. */
internal class BackupStore(private val preferences: DataStore<Preferences>) {
    val memory: Flow<BackupMemory> = preferences.data.map { it.toMemory() }.distinctUntilChanged()

    /** The last backup of another folder is forgotten: the new one has none. */
    suspend fun saveFolder(uri: String, name: String) {
        preferences.edit {
            if (it[FOLDER_URI] != uri) it.forgetLastBackup()
            it[FOLDER_URI] = uri
            it[FOLDER_NAME] = name
        }
    }

    /**
     * Does nothing if another folder was chosen since.
     *
     * @param state null if the backup misses something: the next one is then never useless
     */
    suspend fun saveLastBackup(folderUri: String, backup: LastBackup, state: String?) {
        preferences.edit {
            if (it[FOLDER_URI] != folderUri) return@edit
            it[LAST_AT] = backup.at
            it[LAST_NAME] = backup.fileName
            it[LAST_IS_AUTOMATIC] = backup.isAutomatic
            if (state == null) it -= LAST_STATE else it[LAST_STATE] = state
        }
    }

    suspend fun saveInterruptedRestore(restore: InterruptedRestore?) {
        preferences.edit {
            if (restore == null) {
                it -= RESTORE_URI
                it -= RESTORE_NAME
            } else {
                it[RESTORE_URI] = restore.uri
                it[RESTORE_NAME] = restore.fileName
            }
        }
    }
}

private fun MutablePreferences.forgetLastBackup() {
    this -= LAST_AT
    this -= LAST_NAME
    this -= LAST_IS_AUTOMATIC
    this -= LAST_STATE
}

private fun Preferences.toMemory(): BackupMemory {
    val at = this[LAST_AT]
    val restoreUri = this[RESTORE_URI]
    return BackupMemory(
        folderUri = this[FOLDER_URI],
        folderName = this[FOLDER_NAME],
        lastBackup =
            at?.let {
                LastBackup(it, this[LAST_NAME].orEmpty(), this[LAST_IS_AUTOMATIC] ?: false)
            },
        lastState = this[LAST_STATE],
        interruptedRestore =
            restoreUri?.let { InterruptedRestore(it, this[RESTORE_NAME].orEmpty()) },
    )
}
