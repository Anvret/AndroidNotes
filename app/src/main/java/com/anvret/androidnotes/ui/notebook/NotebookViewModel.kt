package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.model.ToolbarPosition
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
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
    /** The user has swiped once past the last page: the next swipe creates one. */
    val invitesToCreatePage: Boolean = false,
    /** A new page could not be saved, until [NotebookViewModel.onCreatePageErrorShown]. */
    val createPageFailed: Boolean = false,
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
    private val settingsRepository: SettingsRepository,
    private val toolbarRepository: ToolbarRepository,
    private val openNotebooks: OpenNotebooks,
) : ViewModel() {
    /** What the ink canvas works with, without going through [uiState]. */
    val session = EditorSession()

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    private var loading: Job? = null
    private var pageCreation: Job? = null

    init {
        openNotebooks.open(notebookId)
        viewModelScope.launch {
            session.currentPage.collect { index ->
                _uiState.update { it.copy(currentPage = index + 1) }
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
            openNotebooks.awaitCleanup(notebookId)
            try {
                repository.pages(notebookId).collect { pages ->
                    session.setPages(pages)
                    _uiState.update { it.copy(pageCount = pages.size) }
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(loadFailed = true) }
            }
        }
    }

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

    // New page at the end

    fun showNewPageInvitation(isShown: Boolean) = _uiState.update {
        it.copy(invitesToCreatePage = isShown)
    }

    /** Adds a page at the end and shows it. Does nothing while another one is being created. */
    fun createPage() {
        if (pageCreation?.isActive == true) return
        pageCreation = viewModelScope.launch {
            try {
                val edit = repository.appendPage(notebookId)
                session.showPage(edit.pageId)
            } catch (_: IOException) {
                _uiState.update { it.copy(createPageFailed = true) }
            }
        }
    }

    fun onCreatePageErrorShown() = _uiState.update { it.copy(createPageFailed = false) }

    /**
     * The user has left the notebook, and its canvas is gone. Not called by a rotation, nor when
     * the app goes to the background.
     */
    override fun onCleared() = openNotebooks.close(notebookId)
}
