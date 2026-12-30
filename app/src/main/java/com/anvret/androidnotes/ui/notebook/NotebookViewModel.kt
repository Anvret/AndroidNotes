package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.ink.EditorSession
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
)

class NotebookViewModel(
    private val notebookId: UUID,
    private val repository: NotebookRepository,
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
}
