package com.anvret.androidnotes.ui.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.TRASH_RETENTION
import com.anvret.androidnotes.data.TrashPurge
import com.anvret.androidnotes.model.Notebook
import java.io.IOException
import java.util.UUID
import kotlin.math.ceil
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrashUiState(
    /** The last deleted first. Null until they are loaded. */
    val notebooks: List<TrashedNotebook>? = null,
    /** The trash could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** The last action that failed, until [TrashViewModel.onErrorShown]. */
    val error: TrashError? = null,
)

/** [daysLeft] is 0 when the notebook will be purged at the next start of the app. */
data class TrashedNotebook(val id: UUID, val title: String, val daysLeft: Int)

enum class TrashError {
    RESTORE,
    EMPTY,
}

class TrashViewModel(
    private val repository: NotebookRepository,
    private val trashPurge: TrashPurge,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(TrashUiState())
    val uiState: StateFlow<TrashUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        load()
    }

    /** Reads the trash and follows its changes. Called again to retry after a failure. */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                repository.trashedNotebooks.collect { notebooks ->
                    val trashed = notebooks.map { TrashedNotebook(it.id, it.title, daysLeft(it)) }
                    _uiState.update { it.copy(notebooks = trashed) }
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true) }
            }
        }
    }

    /** Puts the notebook back in the library. */
    fun restoreNotebook(id: UUID) = change(TrashError.RESTORE) { repository.restoreNotebook(id) }

    /** Deletes every notebook of the trash for good. */
    fun emptyTrash() = change(TrashError.EMPTY) { trashPurge.emptyTrash() }

    fun onErrorShown() = _uiState.update { it.copy(error = null) }

    /** Rounded up: a notebook deleted just now has 30 days left. */
    private fun daysLeft(notebook: Notebook): Int {
        val age = (now() - (notebook.deletedAt ?: 0)).milliseconds
        val retentionDays = TRASH_RETENTION.inWholeDays.toInt()
        // Out of the range if the clock of the tablet changed.
        return ceil((TRASH_RETENTION - age) / 1.days).toInt().coerceIn(0, retentionDays)
    }

    private fun change(error: TrashError, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (_: IOException) {
                _uiState.update { it.copy(error = error) }
            }
        }
    }
}
