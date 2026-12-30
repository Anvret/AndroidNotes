package com.anvret.androidnotes.debug

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TestNotebookViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private val notebooks = FakeNotebookRepository()
    private val viewModel by lazy { viewModel(pageCount = 2) }

    private fun viewModel(pageCount: Int) =
        TestNotebookViewModel(
            TestNotebookGenerator(
                notebooks,
                JournalStrokeRepository(folder.root),
                title = "Test",
                incompleteTitle = "Unfinished",
                pageCount = pageCount,
            ),
        )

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

    @Test
    fun `leaving the screen stops the work and drops the notebook`() = runBlocking {
        val screen = ViewModelStore()
        val factory = viewModelFactory { initializer { viewModel(pageCount = 1_000) } }
        val viewModel = ViewModelProvider.create(screen, factory)[TestNotebookViewModel::class]
        viewModel.generate()
        viewModel.uiState.first { it is TestNotebookUiState.Running && it.donePages > 0 }

        val work = viewModel.viewModelScope.coroutineContext.job.children.toList()
        screen.clear()
        // Not only until the notebook is in the trash: the work must not outlive the main thread.
        withTimeout(30.seconds) { work.joinAll() }

        assertEquals("Unfinished", notebooks.trashedNotebooks.first().single().title)
        assertTrue(notebooks.allPages.value.size < 1_000)
    }
}
