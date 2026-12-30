package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.ToolSettingsRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.ToolSettings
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
    val toolbar: ToolbarUiState = ToolbarUiState(),
)

/** Apart from the rest, so that the toolbar does not recompose when a scroll changes the page. */
data class ToolbarUiState(
    /** What the stylus does. */
    val tool: Tool = Tool.PEN,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val showRulerButton: Boolean = false,
    /** How many favorite colors, and how many favorite widths, are shown. */
    val favoriteCount: Int = AppSettings().favoriteCount,
    val toolSettings: ToolSettings = ToolSettings(),
    /** Null until it is loaded. */
    val position: ToolbarPosition? = null,
)

class NotebookViewModel(
    private val notebookId: UUID,
    private val repository: NotebookRepository,
    private val settingsRepository: SettingsRepository,
    private val toolbarRepository: ToolbarRepository,
    private val toolSettingsRepository: ToolSettingsRepository,
) : ViewModel() {
    /** What the ink canvas works with, without going through [uiState]. */
    val session = EditorSession()

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        viewModelScope.launch {
            session.currentPage.collect { index ->
                _uiState.update { it.copy(currentPage = index + 1) }
            }
        }
        viewModelScope.launch { followSettings() }
        viewModelScope.launch { loadToolbar() }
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

    /** Changes the favorites or the options of the tools. */
    fun changeToolSettings(transform: (ToolSettings) -> ToolSettings) {
        showToolSettings(transform(session.toolSettings))
        viewModelScope.launch {
            try {
                // On what is saved: if it could not be read, the defaults must not replace it.
                toolSettingsRepository.update(transform)
            } catch (_: IOException) {
                // Not worth a message: the change stays until the notebook is closed.
            }
        }
    }

    private fun showToolSettings(toolSettings: ToolSettings) {
        session.toolSettings = toolSettings
        updateToolbar { it.copy(toolSettings = toolSettings) }
    }

    private fun updateToolbar(transform: (ToolbarUiState) -> ToolbarUiState) = _uiState.update {
        it.copy(toolbar = transform(it.toolbar))
    }

    private suspend fun followSettings() {
        try {
            settingsRepository.settings.collect { settings ->
                updateToolbar {
                    it.copy(
                        showRulerButton = settings.showRulerButton,
                        favoriteCount = settings.favoriteCount,
                    )
                }
            }
        } catch (_: IOException) {
            // The toolbar keeps what it shows: a notebook can be used without the settings.
        }
    }

    /** The position comes last, because it shows the toolbar. */
    private suspend fun loadToolbar() {
        try {
            showToolSettings(toolSettingsRepository.toolSettings())
        } catch (_: IOException) {
            // The tools keep their defaults.
        }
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
