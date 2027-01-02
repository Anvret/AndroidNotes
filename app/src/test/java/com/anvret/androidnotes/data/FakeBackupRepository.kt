package com.anvret.androidnotes.data

import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** Remembers what is asked. A test sets [saved] and [task] as the real one would. */
class FakeBackupRepository : BackupRepository {
    val saved = MutableStateFlow(BackupStatus())
    override val task = MutableStateFlow<BackupTask?>(null)

    /** Thrown by every read and write while it is set. */
    var failure: IOException? = null

    override val status: Flow<BackupStatus> = saved.onEach { failure?.let { throw it } }

    override val hasFolder: Flow<Boolean> = status.map { it.folderName != null }

    override suspend fun chooseFolder(uri: String) {
        failure?.let { throw it }
        saved.value = BackupStatus(folderName = uri)
    }

    override fun startBackup() {
        task.value = BackupTask.Running(BackupTask.Kind.BACKUP)
    }

    val restoredUris = mutableListOf<String>()

    override fun startRestore(uri: String) {
        restoredUris += uri
        task.value = BackupTask.Running(BackupTask.Kind.RESTORE)
    }

    override fun cancel() {
        task.value = null
    }

    override fun dismissTask() {
        task.value = null
    }

    override suspend fun forgetInterruptedRestore(restore: InterruptedRestore) {
        failure?.let { throw it }
        saved.value =
            saved.value.copy(interruptedRestores = saved.value.interruptedRestores - restore)
    }

    override suspend fun backUp(isAutomatic: Boolean) = throw NotImplementedError()

    override suspend fun hasChangedSinceLastBackup(evenIfIncomplete: Boolean) =
        throw NotImplementedError()

    override suspend fun backups() = throw NotImplementedError()

    override suspend fun isRestorable(backup: SavedBackup) = throw NotImplementedError()

    override suspend fun deleteAutomaticBackups(
        choose: suspend (List<SavedBackup>) -> List<SavedBackup>,
    ) = throw NotImplementedError()
}
