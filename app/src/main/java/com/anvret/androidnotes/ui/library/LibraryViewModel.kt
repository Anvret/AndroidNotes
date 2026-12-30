package com.anvret.androidnotes.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.ThumbnailRepository
import com.anvret.androidnotes.export.NotebookExporter
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.ui.export.PdfExport
import com.anvret.androidnotes.ui.export.PdfExportUiState
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
    /** The PDF export of a notebook, or null if there is none. */
    val export: PdfExportUiState? = null,
)

enum class LibraryError {
    CREATE,
    RENAME,
    DELETE,
}

class LibraryViewModel(
    private val repository: NotebookRepository,
    private val settingsRepository: SettingsRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val exporter: NotebookExporter,
    private val openNotebooks: OpenNotebooks,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private val export =
        PdfExport(viewModelScope) { state -> _uiState.update { it.copy(export = state) } }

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

    /**
     * The picture of the first page of a notebook, as the bytes of a WebP image, or null if there
     * is none. It is not in [uiState], so that the list never waits for it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun thumbnail(notebookId: UUID, theme: PageTheme): Flow<ByteArray?> =
        repository
            .pages(notebookId)
            .map { it.firstOrNull() }
            .distinctUntilChanged()
            .flatMapLatest<Page?, ByteArray?> { page ->
                if (page == null) flowOf(null) else thumbnailRepository.thumbnail(page, theme)
            }
            .catch { if (it is IOException) emit(null) else throw it }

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

    /** Makes a PDF of the whole notebook, then shares it. */
    fun exportNotebook(id: UUID) =
        export.start(
            flow {
                // A notebook that was just left may still save its last strokes.
                openNotebooks.awaitClosed(id)
                emitAll(exporter.export(id))
            },
        )

    /** Cancels the export, or ends it once it is shared or its error is read. */
    fun closeExport() = export.close()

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
