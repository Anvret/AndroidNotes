package com.anvret.androidnotes.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface TestNotebookUiState {
    data object Ready : TestNotebookUiState

    data class Running(val donePages: Int) : TestNotebookUiState

    data object Done : TestNotebookUiState

    data object Failed : TestNotebookUiState
}

/** Leaving the screen cancels the work, a rotation does not. */
internal class TestNotebookViewModel(private val generator: TestNotebookGenerator) : ViewModel() {
    private val _uiState = MutableStateFlow<TestNotebookUiState>(TestNotebookUiState.Ready)
    val uiState: StateFlow<TestNotebookUiState> = _uiState.asStateFlow()

    val pageCount: Int
        get() = generator.pageCount

    /** Does nothing while a notebook is being made. */
    fun generate() {
        if (_uiState.value is TestNotebookUiState.Running) return
        _uiState.value = TestNotebookUiState.Running(donePages = 0)
        viewModelScope.launch {
            _uiState.value =
                try {
                    generator.generate { _uiState.value = TestNotebookUiState.Running(it) }
                    TestNotebookUiState.Done
                } catch (_: IOException) {
                    TestNotebookUiState.Failed
                }
        }
    }
}
