package com.anvret.androidnotes.data

import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

/** Keeps it in memory. */
class FakeAutoBackupRepository : AutoBackupRepository {
    val saved = MutableStateFlow(AutoBackupState())

    /** Thrown by every read while it is set. */
    var readFailure: IOException? = null

    /** Thrown by every write while it is set. */
    var writeFailure: IOException? = null

    override val state: Flow<AutoBackupState> = saved.onEach { readFailure?.let { throw it } }

    override suspend fun setEnabled(isEnabled: Boolean) = write {
        it.copy(isEnabled = isEnabled)
    }

    override suspend fun setFolderOffered() = write { it.copy(wasFolderOffered = true) }

    override suspend fun saveLastRun(run: AutoBackupRun) = write { it.copy(lastRun = run) }

    private fun write(change: (AutoBackupState) -> AutoBackupState) {
        writeFailure?.let { throw it }
        saved.update(change)
    }
}
