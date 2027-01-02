package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupProgress
import com.anvret.androidnotes.data.BackupReport
import com.anvret.androidnotes.data.BackupRepository
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.BackupTask
import com.anvret.androidnotes.data.BackupTask.Kind
import com.anvret.androidnotes.data.InterruptedRestore
import com.anvret.androidnotes.data.LastBackup
import com.anvret.androidnotes.data.RestoreReport
import com.anvret.androidnotes.data.SavedBackup
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The names of the files, to not open every file of a folder such as the downloads. */
private const val NAME_PREFIX = "AndroidNotes"

/**
 * There must be one instance for the whole app: it runs one backup or restore at a time, in
 * [scope], which outlives the screens. If the app is killed meanwhile, a backup leaves a temporary
 * file that a later one deletes, and a restore is remembered as interrupted.
 */
internal class FolderBackupRepository(
    private val store: BackupStore,
    private val storage: BackupStorage,
    private val creator: BackupCreator,
    private val restorer: BackupRestorer,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BackupRepository {
    override val hasFolder: Flow<Boolean> =
        store.memory.map { it.folderUri != null }.distinctUntilChanged()

    /** Held by what runs. */
    private val running = Mutex()

    private val _task = MutableStateFlow<BackupTask?>(null)
    override val task: StateFlow<BackupTask?> = _task.asStateFlow()

    /** What [startBackup] or [startRestore] started. */
    private var job: Job? = null

    /** Increases to look at the folder again. */
    private val folderChecks = MutableStateFlow(0)

    override val status: Flow<BackupStatus> =
        combine(store.memory, folderChecks) { memory, _ ->
                val folder =
                    memory.folderUri?.let { uri ->
                        try {
                            storage.folder(uri)
                        } catch (_: IOException) {
                            null
                        }
                    }
                BackupStatus(
                    folder?.name ?: memory.folderName,
                    isFolderMissing = memory.folderUri != null && folder == null,
                    if (folder == null) memory.lastBackup else lastBackup(folder, memory),
                    memory.interruptedRestores,
                )
            }
            .flowOn(dispatcher)

    private suspend fun lastBackup(folder: BackupFolder, memory: BackupMemory): LastBackup? =
        try {
            val files = folder.list()
            memory.lastBackup?.takeIf { last -> files.any { it.name == last.fileName } }
                ?: savedBackups(files, creator.deviceId()).firstOrNull()?.let {
                    LastBackup(it.createdAt, it.fileName, it.isAutomatic)
                }
        } catch (_: IOException) {
            // It cannot be checked now.
            memory.lastBackup
        }

    override suspend fun chooseFolder(uri: String) =
        withContext(dispatcher) {
            val previous = store.memory.first().folderUri
            storage.keepFolder(uri)
            store.saveFolder(uri, storage.folder(uri).name)
            if (previous != null && previous != uri) storage.releaseFolder(previous)
            // The same folder can have come back.
            folderChecks.update { it + 1 }
        }

    override fun startBackup() =
        start(Kind.BACKUP) { onProgress ->
            BackupTask.BackedUp(createBackup(isAutomatic = false, onProgress))
        }

    override fun startRestore(uri: String) {
        val state = RestoreState()
        start(Kind.RESTORE, state) { onProgress ->
            BackupTask.Restored(restore(uri, state, onProgress))
        }
    }

    /** What a restore that stops has already done. */
    private class RestoreState {
        /** It had started to change something. */
        var isPartial = false

        /** It resumes one that had changed something already. */
        var wasResumed = false
    }

    private fun start(
        kind: Kind,
        restore: RestoreState? = null,
        action: suspend ((BackupProgress) -> Unit) -> BackupTask,
    ) {
        // One that is being cancelled still runs.
        if (job?.isCompleted == false) return
        _task.value = BackupTask.Running(kind)
        val started = scope.launch {
            _task.value =
                try {
                    running.withLock {
                        action { progress ->
                            _task.update {
                                (it as? BackupTask.Running)?.copy(progress = progress) ?: it
                            }
                        }
                    }
                } catch (e: IOException) {
                    BackupTask.Failed(
                        kind,
                        e.toBackupError(),
                        isPartial = restore?.isPartial == true,
                        wasResumed = restore?.wasResumed == true,
                    )
                }
            folderChecks.update { it + 1 }
        }
        job = started
        // Also if it is cancelled before it starts.
        started.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                val hasChanged = restore != null && (restore.isPartial || restore.wasResumed)
                val result = if (hasChanged) BackupTask.RestoreCancelled else null
                // The next one may have started already.
                _task.update {
                    if ((it as? BackupTask.Running)?.isCancelling == true) result else it
                }
            }
        }
    }

    override fun cancel() {
        _task.update { (it as? BackupTask.Running)?.copy(isCancelling = true) ?: it }
        job?.cancel()
    }

    override fun dismissTask() = _task.update { it as? BackupTask.Running }

    /** The other interrupted restores stay: each one has changed something of its own. */
    private suspend fun restore(
        uri: String,
        state: RestoreState,
        onProgress: (BackupProgress) -> Unit,
    ): RestoreReport =
        withContext(dispatcher) {
            var isRemembered = store.memory.first().interruptedRestores.any { it.uri == uri }
            state.wasResumed = isRemembered
            storage.keepFile(uri)
            try {
                val file = storage.file(uri)
                val report =
                    restorer.restore(
                        file::openInput,
                        file.size(),
                        onChecked = {
                            store.addInterruptedRestore(InterruptedRestore(uri, file.name))
                            isRemembered = true
                            state.isPartial = true
                        },
                        onProgress,
                    )
                if (report.incomplete == null) {
                    store.removeInterruptedRestore(uri)
                    isRemembered = false
                }
                report
            } finally {
                if (!isRemembered) storage.releaseFile(uri)
            }
        }

    override suspend fun forgetInterruptedRestore(restore: InterruptedRestore) =
        withContext(dispatcher) {
            store.removeInterruptedRestore(restore.uri)
            storage.releaseFile(restore.uri)
        }

    override suspend fun backUp(isAutomatic: Boolean): BackupReport =
        try {
            running.withLock { createBackup(isAutomatic) {} }
        } finally {
            folderChecks.update { it + 1 }
        }

    private suspend fun createBackup(
        isAutomatic: Boolean,
        onProgress: (BackupProgress) -> Unit,
    ): BackupReport =
        withContext(dispatcher) {
            val uri =
                store.memory.first().folderUri ?: throw BackupException(BackupError.FOLDER_MISSING)
            val folder = storage.folder(uri)
            // Before: what changes during the backup may not be in it.
            val state = creator.currentState()
            val created =
                try {
                    creator.create(folder, isAutomatic, onProgress)
                } catch (e: IOException) {
                    // Whatever failed, if the folder is gone that is why. Else this does nothing.
                    storage.folder(uri)
                    throw e
                }
            try {
                val backup = LastBackup(created.createdAt, created.report.fileName, isAutomatic)
                store.saveLastBackup(uri, backup, state, created.report.isComplete)
            } catch (_: IOException) {
                // The backup is there all the same.
            }
            created.report
        }

    override suspend fun hasChangedSinceLastBackup(evenIfIncomplete: Boolean): Boolean =
        withContext(dispatcher) {
            val memory = store.memory.first()
            val lastState =
                memory.lastState
                    ?: memory.lastIncompleteState.takeIf { evenIfIncomplete }
                    ?: return@withContext true
            val isThere =
                try {
                    folder().list().any { it.name == memory.lastBackup?.fileName }
                } catch (_: IOException) {
                    // A new backup will tell what is wrong with the folder.
                    false
                }
            !isThere || lastState != creator.currentState()
        }

    override suspend fun backups(): List<SavedBackup> =
        withContext(dispatcher) { savedBackups(folder().list(), creator.deviceId()) }

    /** The newest first. */
    private fun savedBackups(files: List<BackupDocument>, deviceId: UUID): List<SavedBackup> =
        files.mapNotNull { savedBackup(it, deviceId) }.sortedByDescending { it.createdAt }

    private suspend fun folder(): BackupFolder {
        val uri = store.memory.first().folderUri
        return storage.folder(uri ?: throw BackupException(BackupError.FOLDER_MISSING))
    }

    private fun savedBackup(document: BackupDocument, deviceId: UUID): SavedBackup? {
        val name = document.name
        if (!name.startsWith(NAME_PREFIX) || BackupNames.isTemporary(name)) return null
        val header =
            try {
                readHeader(document::openInput)
            } catch (_: BackupException) {
                // Another file, or one that this app could not restore.
                return null
            }
        return SavedBackup(
            document.uri,
            name,
            header.createdAt,
            header.isAutomatic,
            isFromThisDevice = header.deviceId == deviceId,
        )
    }

    override suspend fun isRestorable(backup: SavedBackup): Boolean =
        withContext(dispatcher) {
            val document = folder().list().find { it.uri == backup.uri } ?: return@withContext false
            val context = currentCoroutineContext()
            try {
                checkBackup(document::openInput) { context.ensureActive() }
                true
            } catch (e: BackupException) {
                // That one may be read another time.
                if (e.error == BackupError.FILE_UNREADABLE) throw e
                false
            }
        }

    override suspend fun deleteAutomaticBackups(
        choose: suspend (List<SavedBackup>) -> List<SavedBackup>,
    ): Set<String> =
        try {
            running.withLock {
                withContext(dispatcher) {
                    val deviceId = creator.deviceId()
                    val files = folder().list()
                    val chosen = choose(savedBackups(files, deviceId))
                    // Read now: a restore may have been interrupted since the last look.
                    val restores = store.memory.first().interruptedRestores
                    val deleted = mutableSetOf<String>()
                    for (backup in chosen) {
                        val isRestored = restores.any {
                            it.uri == backup.uri || it.fileName == backup.fileName
                        }
                        if (isRestored) continue
                        val document = files.find { it.uri == backup.uri } ?: continue
                        // What the file says now: it could have been replaced by one made by hand.
                        if (savedBackup(document, deviceId) != backup || !backup.isAutomatic) {
                            throw IOException("${backup.fileName} is not an automatic backup")
                        }
                        document.delete()
                        deleted += backup.fileName
                    }
                    deleted
                }
            }
        } finally {
            folderChecks.update { it + 1 }
        }
}
