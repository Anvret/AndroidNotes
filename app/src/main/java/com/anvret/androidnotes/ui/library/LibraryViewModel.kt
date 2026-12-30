package com.anvret.androidnotes.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    /** The most recently modified first. Null until they are loaded. */
    val notebooks: List<Notebook>? = null,
    /** The notebooks could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** The last action that failed, until [LibraryViewModel.onErrorShown]. */
    val error: LibraryError? = null,
    /** The page defaults of a new notebook come from here. */
    val settings: AppSettings = AppSettings(),
)

enum class LibraryError {
    CREATE,
    RENAME,
    DELETE,
}

class LibraryViewModel(
    private val repository: NotebookRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        load()
        followSettings()
    }

    /** Reads the notebooks and follows their changes. Called again to retry after a failure. */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                repository.notebooks.collect { notebooks ->
                    _uiState.update { it.copy(notebooks = notebooks) }
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true) }
            }
        }
    }

    private fun followSettings() {
        viewModelScope.launch {
            try {
                settingsRepository.settings.collect { settings ->
                    _uiState.update { it.copy(settings = settings) }
                }
            } catch (_: IOException) {
                // A notebook can still be created, from the standard defaults.
            }
        }
    }

    fun createNotebook(
        title: String,
        format: PageFormat,
        orientation: PageOrientation,
        background: PageBackground,
    ) =
        change(LibraryError.CREATE) {
            repository.createNotebook(title.trim(), format, orientation, background)
        }

    /** Ignores a blank title. */
    fun renameNotebook(id: UUID, title: String) {
        if (title.isBlank()) return
        change(LibraryError.RENAME) { repository.renameNotebook(id, title.trim()) }
    }

    /** Moves the notebook to the trash. */
    fun deleteNotebook(id: UUID) = change(LibraryError.DELETE) { repository.deleteNotebook(id) }

    fun onErrorShown() = _uiState.update { it.copy(error = null) }

    private fun change(error: LibraryError, action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (_: IOException) {
                _uiState.update { it.copy(error = error) }
            }
        }
    }
}
