package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.ThumbnailRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.ToolbarPosition
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NotebookUiState(
    /** 0 until the pages are loaded. */
    val pageCount: Int = 0,
    /** The page being read, from 1. 0 if there is none. */
    val currentPage: Int = 0,
    /** The pages could not be read. The user can try again. */
    val loadFailed: Boolean = false,
    /** Null while it is closed. */
    val pageOverview: PageOverviewUiState? = null,
    /** A page could not be moved, until [NotebookViewModel.onPageMoveErrorShown]. */
    val pageMoveFailed: Boolean = false,
    val toolbar: ToolbarUiState = ToolbarUiState(),
)

/** Apart from the rest, so that the toolbar does not recompose when a scroll changes the page. */
data class ToolbarUiState(
    /** What the stylus does. */
    val tool: Tool = Tool.PEN,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val showRulerButton: Boolean = false,
    /** Null until it is loaded. */
    val position: ToolbarPosition? = null,
)

class NotebookViewModel(
    private val notebookId: UUID,
    private val repository: NotebookRepository,
    private val thumbnailRepository: ThumbnailRepository,
    private val settingsRepository: SettingsRepository,
    private val toolbarRepository: ToolbarRepository,
) : ViewModel() {
    /** What the ink canvas works with, without going through [uiState]. */
    val session = EditorSession()

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    /** In the order the user made them. */
    private val pendingMoves = mutableListOf<PendingMove>()

    private var loading: Job? = null

    init {
        viewModelScope.launch {
            session.currentPage.collect { index ->
                _uiState.update { it.copy(currentPage = index + 1) }
                refreshPageOverview()
            }
        }
        viewModelScope.launch { followSettings() }
        viewModelScope.launch { loadToolbarPosition() }
        load()
    }

    /** Reads the pages and follows their changes. Called again to retry after a failure. */
    fun load() {
        loading?.cancel()
        _uiState.update { it.copy(loadFailed = false) }
        loading = viewModelScope.launch {
            try {
                repository.pages(notebookId).collect { pages ->
                    session.setPages(pages)
                    _uiState.update { it.copy(pageCount = pages.size) }
                    refreshPageOverview()
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true, pageOverview = null) }
            }
        }
    }

    // Thumbnail view of the pages

    fun openPageOverview() = _uiState.update { it.copy(pageOverview = pageOverview()) }

    fun closePageOverview() = _uiState.update { it.copy(pageOverview = null) }

    /** Goes to a page chosen in the thumbnail view. */
    fun openPage(id: UUID) {
        closePageOverview()
        session.showPage(id)
    }

    /** The picture of a page, as the bytes of a WebP image. */
    fun thumbnail(page: Page): Flow<ByteArray> = thumbnailRepository.thumbnail(page)

    /** Moves a page right after another, or to the start. Shown at once, taken back if it fails. */
    fun movePage(pageId: UUID, afterPageId: UUID?) {
        val move = PendingMove(pageId, afterPageId)
        pendingMoves += move
        refreshPageOverview()
        viewModelScope.launch {
            try {
                // The only place that gets the edit of a move, for the undo history to come.
                val edit = repository.movePage(pageId, afterPageId)
                if (edit == null) pendingMoves -= move else move.savedAt = edit.after.updatedAt
            } catch (_: IOException) {
                pendingMoves -= move
                _uiState.update { it.copy(pageMoveFailed = true) }
            }
            refreshPageOverview()
        }
    }

    fun onPageMoveErrorShown() = _uiState.update { it.copy(pageMoveFailed = false) }

    /** To call when the pages, the page being read or the pending moves change. */
    private fun refreshPageOverview() {
        pendingMoves.removeAll { it.isIn(session.pages) }
        if (_uiState.value.pageOverview != null) openPageOverview()
    }

    private fun pageOverview() =
        PageOverviewUiState(
            pages = pendingMoves.fold(session.pages) { pages, move -> move.applyTo(pages) },
            currentPageId = session.pages.getOrNull(session.currentPage.value)?.id,
        )

    fun selectTool(tool: Tool) = updateToolbar { it.copy(tool = tool) }

    /** Remembers where the user dropped the toolbar. */
    fun moveToolbar(position: ToolbarPosition) {
        updateToolbar { it.copy(position = position) }
        viewModelScope.launch {
            try {
                toolbarRepository.savePosition(position)
            } catch (_: IOException) {
                // Not worth a message: the bar stays there until the notebook is closed.
            }
        }
    }

    private fun updateToolbar(transform: (ToolbarUiState) -> ToolbarUiState) = _uiState.update {
        it.copy(toolbar = transform(it.toolbar))
    }

    private suspend fun followSettings() {
        try {
            settingsRepository.settings.collect { settings ->
                updateToolbar { it.copy(showRulerButton = settings.showRulerButton) }
            }
        } catch (_: IOException) {
            // The toolbar keeps what it shows: a notebook can be used without the settings.
        }
    }

    private suspend fun loadToolbarPosition() {
        val position =
            try {
                toolbarRepository.position()
            } catch (_: IOException) {
                // The toolbar is the only way back: it is shown whatever happens.
                ToolbarPosition.DEFAULT
            }
        updateToolbar { it.copy(position = position) }
    }
}
