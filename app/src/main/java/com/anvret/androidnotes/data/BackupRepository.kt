package com.anvret.androidnotes.data

import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The backups of all the notebooks, trash included, in a folder that the user chose, and their
 * restoration (ADR 0006).
 *
 * A backup or a restore started here goes on when its screen is left. One runs at a time. Files and
 * folders are given as the text of the content URI that the Android pickers return.
 *
 * The suspend functions and the flows fail with an [IOException] when the storage does.
 */
interface BackupRepository {
    /** What to show in the settings. */
    val status: Flow<BackupStatus>

    /** Whether a folder was chosen, there or not. Cheap: it does not look at the folder. */
    val hasFolder: Flow<Boolean>

    /** What runs or has just ended, until [dismissTask]. Null if there is nothing to show. */
    val task: StateFlow<BackupTask?>

    /** Keeps the access to a folder, in place of the previous one, and uses it from now on. */
    suspend fun chooseFolder(uri: String)

    /** Makes a backup by hand. Does nothing if something runs. */
    fun startBackup()

    /**
     * Restores a backup. Nothing changes before the whole file is checked. If it stops after that,
     * what is done stays, and restoring the same file again does the rest. Does nothing if
     * something runs.
     */
    fun startRestore(uri: String)

    /** Stops what [startBackup] or [startRestore] started. */
    fun cancel()

    /** Forgets the result that [task] shows. */
    fun dismissTask()

    /** Forgets a restore that did not end: see [BackupStatus.interruptedRestores]. */
    suspend fun forgetInterruptedRestore(restore: InterruptedRestore)

    // For the automatic backup.

    /**
     * Makes a backup and returns once it is checked, without showing anything in [task]. Waits if
     * something else runs.
     *
     * @throws BackupException for example with [BackupError.FOLDER_MISSING] without a folder
     */
    suspend fun backUp(isAutomatic: Boolean): BackupReport

    /**
     * Whether something changed since the last backup, made by hand or not, or if that one is not
     * in the folder any more. It only looks at the dates of the rows and of the files. It never
     * misses a change, but can report one after a mere compaction.
     *
     * After an incomplete backup, something has always changed, unless [evenIfIncomplete]: then it
     * is compared with that backup, so that a page that stays unreadable does not make the same
     * backup again and again.
     */
    suspend fun hasChangedSinceLastBackup(evenIfIncomplete: Boolean = false): Boolean

    /**
     * The backups of the folder, the newest first: those whose first bytes say so. The files are
     * not checked. The other files of the folder are left out.
     *
     * @throws BackupException with [BackupError.FOLDER_MISSING]
     */
    suspend fun backups(): List<SavedBackup>

    /**
     * Reads the whole file, as a restore would check it first. Blocks as long as reading it takes.
     *
     * @return false if it could not be restored (damaged, cut, not a backup, from a newer app) or
     *   if it is not in the folder any more
     * @throws IOException if it cannot be read now: the folder or the file does not answer
     */
    suspend fun isRestorable(backup: SavedBackup): Boolean

    /**
     * While no backup or restore runs (it waits for them, and none starts meanwhile), gives
     * [choose] the backups of the folder, as [backups] does, and deletes those it returns. Each one
     * is read again first: a backup made by hand fails. One that an interrupted restore names, by
     * its URI or its name, is never deleted.
     *
     * @return the names of those deleted
     */
    suspend fun deleteAutomaticBackups(
        choose: suspend (List<SavedBackup>) -> List<SavedBackup>,
    ): Set<String>
}

data class BackupStatus(
    /** The name of the chosen folder, or null if there is none. */
    val folderName: String? = null,
    /** The folder was removed, or Android does not give access to it any more. */
    val isFolderMissing: Boolean = false,
    /**
     * The one that the app remembers if it is still in the folder, else the newest one found there:
     * the app may have been reinstalled, or the file deleted.
     */
    val lastBackup: LastBackup? = null,
    /**
     * The restores that were cancelled, that failed, or during which the app was killed, the oldest
     * first. Each one stays until the same file is restored to its end, or it is forgotten.
     */
    val interruptedRestores: List<InterruptedRestore> = emptyList(),
)

/** @property at epoch milliseconds */
data class LastBackup(val at: Long, val fileName: String, val isAutomatic: Boolean)

data class InterruptedRestore(val uri: String, val fileName: String)

/** A backup in the folder. [createdAt] is in epoch milliseconds. */
data class SavedBackup(
    val uri: String,
    val fileName: String,
    val createdAt: Long,
    val isAutomatic: Boolean,
    /** Made by this install of the app: its header has the ID of this device. */
    val isFromThisDevice: Boolean,
)

sealed interface BackupTask {
    enum class Kind {
        BACKUP,
        RESTORE,
    }

    data class Running(
        val kind: Kind,
        val progress: BackupProgress = BackupProgress(),
        /** It stops as soon as it can. */
        val isCancelling: Boolean = false,
    ) : BackupTask

    data class BackedUp(val report: BackupReport) : BackupTask

    data class Restored(val report: RestoreReport) : BackupTask

    data class Failed(
        val kind: Kind,
        val error: BackupError,
        /** A restore had started to change something. What is restored stays. */
        val isPartial: Boolean = false,
        /**
         * A restore that had been interrupted was resumed: what it restored then stays, even if
         * this one changed nothing.
         */
        val wasResumed: Boolean = false,
    ) : BackupTask

    /** A restore was cancelled after it had started to change something, or was resumed. */
    data object RestoreCancelled : BackupTask
}

data class BackupProgress(
    val step: BackupStep = BackupStep.PREPARING,
    val done: Long = 0,
    /** 0 if it is not known. */
    val total: Long = 0,
)

enum class BackupStep {
    PREPARING,
    /** Counted in pages. */
    WRITING_PAGES,
    /** Counted in files. */
    WRITING_ASSETS,
    /** Counted in bytes. */
    CHECKING,
    /** Counted in files. */
    RESTORING_ASSETS,
    /** Counted in pages. */
    RESTORING_PAGES,
}

data class BackupReport(
    val fileName: String,
    val notebookCount: Int,
    val notes: List<BackupNote> = emptyList(),
) {
    /** Whether all the ink of this device is in it, damaged files included. */
    val isComplete: Boolean
        get() = notes.none { it.kind == BackupNoteKind.NOT_SAVED }
}

data class RestoreReport(
    val notebookCount: Int,
    val notes: List<BackupNote> = emptyList(),
    /** Why something could not be written, if so: restoring the same file again does the rest. */
    val incomplete: BackupError? = null,
)

/** Something that the user should know about a notebook. */
data class BackupNote(
    val kind: BackupNoteKind,
    /** Maybe empty, like any title. */
    val notebookTitle: String,
    /** How many pages or files. 1 for the notebook itself. */
    val count: Int = 1,
)

enum class BackupNoteKind {
    // When a backup is made.

    /** Pages that the disk did not give back. What they hold is missing in the backup. */
    NOT_SAVED,

    /** Pages that cannot be read entirely. Their files are in the backup, as they are. */
    SAVED_AS_DAMAGED,

    // Both.

    /** Files of images or PDFs that are missing or damaged. */
    MISSING_ASSETS,

    // When it is restored, first what is missing.

    /** Pages that were already damaged when the backup was made. */
    DAMAGED_IN_BACKUP,

    /** Pages of this device that cannot be read, and that could not be replaced. */
    NOT_READABLE_HERE,

    /** Pages that could not be written. */
    NOT_WRITTEN,

    /** The notebook was being deleted for good meanwhile. */
    BEING_DELETED,

    /** Deleted here since the backup: they stay deleted. */
    STILL_DELETED_PAGES,

    /** Their paper changed here since the backup, and cuts some of the ink of the backup. */
    CUT_PAGES,

    /** The notebook was open: what the backup deletes in it stays. */
    WAITS_FOR_CLOSE,

    /** Pages of this device that were damaged, and are repaired. */
    REPAIRED_PAGES,

    /** The notebook was in the trash or deleted since the backup: it is back as a new one. */
    BACK_AS_COPY,

    /** The notebook went to the trash, where it was in this newer backup. */
    MOVED_TO_TRASH,

    /**
     * The notebook is in the trash in this newer backup, but stays here: some of its ink could not
     * be read, and may be newer.
     */
    DELETION_REFUSED,
}

/** Why a backup or a restore failed. For a restore, nothing was changed. */
class BackupException(val error: BackupError, cause: Throwable? = null) :
    IOException("Backup: $error", cause)

enum class BackupError {
    /** The file is something else. */
    NOT_A_BACKUP,

    /** A part of the backup is missing or changed. */
    DAMAGED,

    /** The backup was made by a newer version of the app. */
    NEWER,

    /** Android does not give the file any more. */
    FILE_UNREADABLE,

    /** There is no folder, or no access to it any more. */
    FOLDER_MISSING,

    /** There is not enough room. */
    FULL,

    /** There is no notebook to back up. */
    NOTHING_TO_SAVE,

    /** What was written could not be read back the same. It was deleted. */
    CHECK_FAILED,

    /** Any other failure of the storage. */
    STORAGE,
}
