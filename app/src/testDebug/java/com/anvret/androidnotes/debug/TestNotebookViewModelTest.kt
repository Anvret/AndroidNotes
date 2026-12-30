package com.anvret.androidnotes.debug

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TestNotebookViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private val notebooks = FakeNotebookRepository()
    private val viewModel by lazy {
        TestNotebookViewModel(
            TestNotebookGenerator(
                notebooks,
                JournalStrokeRepository(folder.root),
                title = "Test",
                incompleteTitle = "Unfinished",
                pageCount = 2,
            ),
        )
    }

    @Test
    fun `a second tap does not start a second notebook`() = runBlocking {
        viewModel.generate()
        viewModel.generate()

        viewModel.uiState.first { it == TestNotebookUiState.Done }
        assertEquals(1, notebooks.allNotebooks.value.size)
    }

    @Test
    fun `a failure is shown and can be tried again`() = runBlocking {
        notebooks.failure = IOException("Full disk")
        viewModel.generate()
        viewModel.uiState.first { it == TestNotebookUiState.Failed }

        notebooks.failure = null
        viewModel.generate()

        viewModel.uiState.first { it == TestNotebookUiState.Done }
        assertEquals(1, notebooks.allNotebooks.value.size)
    }
}
