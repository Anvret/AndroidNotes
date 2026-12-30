package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.ink.testPages
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NotebookViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val notebookId = UUID.randomUUID()
    private val pages = testPages(9, notebookId)
    private val repository =
        FakeNotebookRepository().apply { allPages.value = pages + testPages(3) }
    private val viewModel by lazy { NotebookViewModel(notebookId, repository) }

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `the pages of the notebook go to the session, only their count to the screen`() {
        assertEquals(NotebookUiState(pageCount = 9, currentPage = 1), state)
        assertEquals(pages, viewModel.session.pages)
    }

    @Test
    fun `the counter follows the scroll`() {
        val session = viewModel.session
        session.viewport.resize(2400, 1600, 10.0)
        session.viewport.scrollBy(0f, 1e6f)
        session.onViewportChanged()

        assertEquals(9, state.currentPage)
    }

    @Test
    fun `a new page is counted`() {
        assertEquals(9, state.pageCount)
        repository.allPages.value = testPages(10, notebookId)
        assertEquals(10, state.pageCount)
    }

    @Test
    fun `a failed read is shown, then can be retried`() {
        repository.failure = IOException("broken")
        assertEquals(NotebookUiState(loadFailed = true), state)

        repository.failure = null
        viewModel.load()

        assertEquals(NotebookUiState(pageCount = 9, currentPage = 1), state)
    }
}
