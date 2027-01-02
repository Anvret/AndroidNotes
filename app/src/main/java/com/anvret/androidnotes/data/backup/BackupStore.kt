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
/** The same, when the last backup is incomplete. Kept apart: [LAST_STATE] must then be missing. */
private val LAST_INCOMPLETE_STATE = stringPreferencesKey("lastIncompleteBackupState")
/** One line for each, the URI then a tab then the name. */
private val RESTORES = stringPreferencesKey("interruptedRestores")

/** What the app remembers about its backups. */
internal data class BackupMemory(
    val folderUri: String?,
    /** As it was when the folder was chosen. */
    val folderName: String?,
    /** In this folder. */
    val lastBackup: LastBackup?,
    /** What [BackupCreator.currentState] gave just before the last backup, if it is complete. */
    val lastState: String?,
    /** The same, if the last backup is incomplete. */
    val lastIncompleteState: String?,
    /** The oldest first. */
    val interruptedRestores: List<InterruptedRestore>,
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
     * @param isComplete false if the backup misses something: the next one is then never useless,
     *   unless the state of this one is asked for (`lastIncompleteState`)
     */
    suspend fun saveLastBackup(
        folderUri: String,
        backup: LastBackup,
        state: String,
        isComplete: Boolean,
    ) {
        preferences.edit {
            if (it[FOLDER_URI] != folderUri) return@edit
            it[LAST_AT] = backup.at
            it[LAST_NAME] = backup.fileName
            it[LAST_IS_AUTOMATIC] = backup.isAutomatic
            if (isComplete) {
                it[LAST_STATE] = state
                it -= LAST_INCOMPLETE_STATE
            } else {
                it -= LAST_STATE
                it[LAST_INCOMPLETE_STATE] = state
            }
        }
    }

    /** In place of the one of the same file, if there is one. */
    suspend fun addInterruptedRestore(restore: InterruptedRestore) {
        preferences.edit {
            val others = it.interruptedRestores().filter { old -> old.uri != restore.uri }
            it.saveInterruptedRestores(others + restore)
        }
    }

    /** Only that of this file: the others are still to end. */
    suspend fun removeInterruptedRestore(uri: String) {
        preferences.edit {
            it.saveInterruptedRestores(it.interruptedRestores().filter { old -> old.uri != uri })
        }
    }
}

private fun MutablePreferences.forgetLastBackup() {
    this -= LAST_AT
    this -= LAST_NAME
    this -= LAST_IS_AUTOMATIC
    this -= LAST_STATE
    this -= LAST_INCOMPLETE_STATE
}

private fun Preferences.interruptedRestores(): List<InterruptedRestore> =
    this[RESTORES].orEmpty().lines().mapNotNull { line ->
        val uri = line.substringBefore('\t')
        if (uri.isEmpty()) null else InterruptedRestore(uri, line.substringAfter('\t', ""))
    }

private fun MutablePreferences.saveInterruptedRestores(restores: List<InterruptedRestore>) {
    if (restores.isEmpty()) {
        this -= RESTORES
        return
    }
    // A content URI is encoded: it has neither. A name could.
    this[RESTORES] =
        restores.joinToString("\n") { "${it.uri}\t${it.fileName.replace(Regex("[\t\n\r]"), " ")}" }
}

private fun Preferences.toMemory(): BackupMemory {
    val at = this[LAST_AT]
    return BackupMemory(
        folderUri = this[FOLDER_URI],
        folderName = this[FOLDER_NAME],
        lastBackup =
            at?.let {
                LastBackup(it, this[LAST_NAME].orEmpty(), this[LAST_IS_AUTOMATIC] ?: false)
            },
        lastState = this[LAST_STATE],
        lastIncompleteState = this[LAST_INCOMPLETE_STATE],
        interruptedRestores = interruptedRestores(),
    )
}
