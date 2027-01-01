package com.anvret.androidnotes.data

import kotlinx.coroutines.flow.Flow

/**
 * The setting of the automatic backup and what its last run did (ADR 0006). The backups themselves
 * are made by [BackupRepository].
 *
 * The suspend functions and the flow fail with an [java.io.IOException] when the storage does.
 */
interface AutoBackupRepository {
    val state: Flow<AutoBackupState>

    suspend fun setEnabled(isEnabled: Boolean)

    /** The app has offered to choose a folder: it never does it again. */
    suspend fun setFolderOffered()

    /** @param run null to forget the last one */
    suspend fun saveLastRun(run: AutoBackupRun?)

    /** The app has just made this automatic backup: see [AutoBackupState.ownBackups]. */
    suspend fun addOwnBackup(fileName: String, isComplete: Boolean)

    /** Forgets the own backups whose name is not in [fileNames]: they are not in the folder. */
    suspend fun keepOwnBackups(fileNames: Set<String>)
}

data class AutoBackupState(
    /** On by default: without a folder it does nothing anyway. */
    val isEnabled: Boolean = true,
    val wasFolderOffered: Boolean = false,
    /** The last run that made a backup, tried to, or is making one. Null if there was none. */
    val lastRun: AutoBackupRun? = null,
    /**
     * The automatic backups that this install made, by file name, and whether each one is complete.
     * Only these can be deleted: a copy or a file of another install never is.
     */
    val ownBackups: Map<String, Boolean> = emptyMap(),
)

/** @property at epoch milliseconds, when the run started */
data class AutoBackupRun(
    val at: Long,
    val result: AutoBackupResult,
    /** Why it failed, for [AutoBackupResult.FAILED] only. */
    val error: BackupError? = null,
)

enum class AutoBackupResult {
    /** A complete backup is in the folder. */
    DONE,

    /** A backup is in the folder, but some ink could not be read. The older ones stay. */
    INCOMPLETE,

    /** No backup was made. */
    FAILED,

    /** It started to make one, and never ended: stopped by Android, or the app was killed. */
    STARTED,
}
