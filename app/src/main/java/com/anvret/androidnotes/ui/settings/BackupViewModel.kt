package com.anvret.androidnotes.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.AutoBackupRepository
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupRepository
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.BackupTask
import com.anvret.androidnotes.data.InterruptedRestore
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BackupUiState(
    /** Null until it is loaded. */
    val status: BackupStatus? = null,
    /** Null until it is loaded, with [status]. */
    val autoBackup: AutoBackupState? = null,
    /** It could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** What runs or has just ended. */
    val task: BackupTask? = null,
    /** The chosen folder could not be kept, until [BackupViewModel.onErrorShown]. */
    val folderFailed: Boolean = false,
    /** The automatic backup setting could not be saved, until [BackupViewModel.onErrorShown]. */
    val settingFailed: Boolean = false,
) {
    val isRunning: Boolean
        get() = task is BackupTask.Running

    val canBackUp: Boolean
        get() = !isRunning && status?.folderName != null && !status.isFolderMissing
}

/**
 * The backup, the restore and the automatic backup. The first two go on in the [repository] when
 * the screen is left.
 */
class BackupViewModel(
    private val repository: BackupRepository,
    private val autoBackups: AutoBackupRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        load()
        viewModelScope.launch {
            repository.task.collect { task -> _uiState.update { it.copy(task = task) } }
        }
    }

    /**
     * Follows the folder, the last backup and the automatic backup. Called again to retry after a
     * failure.
     */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                combine(repository.status, autoBackups.state, ::Pair).collect { (status, auto) ->
                    _uiState.update { it.copy(status = status, autoBackup = auto) }
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true) }
            }
        }
    }

    /** @param uri what the picker of folders returned */
    fun chooseFolder(uri: String) {
        viewModelScope.launch {
            try {
                repository.chooseFolder(uri)
            } catch (_: IOException) {
                _uiState.update { it.copy(folderFailed = true) }
            }
        }
    }

    fun setAutoBackupEnabled(isEnabled: Boolean) {
        viewModelScope.launch {
            try {
                autoBackups.setEnabled(isEnabled)
            } catch (_: IOException) {
                _uiState.update { it.copy(settingFailed = true) }
            }
        }
    }

    fun onErrorShown() = _uiState.update { it.copy(folderFailed = false, settingFailed = false) }

    fun startBackup() = repository.startBackup()

    /** @param uri what the picker of files returned */
    fun startRestore(uri: String) = repository.startRestore(uri)

    fun resumeRestore(restore: InterruptedRestore) = repository.startRestore(restore.uri)

    fun forgetInterruptedRestore(restore: InterruptedRestore) {
        viewModelScope.launch {
            try {
                repository.forgetInterruptedRestore(restore)
            } catch (_: IOException) {
                // It is still shown: the user can touch it again.
            }
        }
    }

    fun cancel() = repository.cancel()

    fun dismissResult() = repository.dismissTask()
}

/** The same thing to know about several notebooks. */
data class BackupNoteGroup(
    val kind: BackupNoteKind,
    /** How many pages, files or notebooks in all. */
    val count: Int,
    /** Maybe empty, like any title. */
    val notebookTitles: List<String>,
)

/** The most important ones first, as in [BackupNoteKind]. */
internal fun List<BackupNote>.grouped(): List<BackupNoteGroup> = groupBy {
    it.kind
}
    .toSortedMap()
    .map { (kind, notes) ->
        BackupNoteGroup(kind, notes.sumOf { it.count }, notes.map { it.notebookTitle })
    }
