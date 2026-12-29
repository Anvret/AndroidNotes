package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeToolbarRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.ToolbarPosition
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NotebookViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val notebookId = UUID.randomUUID()
    private val pages = testPages(9, notebookId)
    private val repository =
        FakeNotebookRepository().apply { allPages.value = pages + testPages(3) }
    private val settings = FakeSettingsRepository()
    private val toolbar = FakeToolbarRepository(ToolbarPosition(0.2f, 0.9f))
    private val openNotebooks = OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined))
    private val viewModel by lazy {
        NotebookViewModel(notebookId, repository, settings, toolbar, openNotebooks)
    }
    private val loadedToolbar = ToolbarUiState(position = toolbar.saved)

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `the pages of the notebook go to the session, only their count to the screen`() {
        assertEquals(
            NotebookUiState(pageCount = 9, currentPage = 1, toolbar = loadedToolbar),
            state,
        )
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
        assertEquals(NotebookUiState(loadFailed = true, toolbar = loadedToolbar), state)

        repository.failure = null
        viewModel.load()

        assertEquals(
            NotebookUiState(pageCount = 9, currentPage = 1, toolbar = loadedToolbar),
            state,
        )
    }

    @Test
    fun `the chosen tool is selected, and the pen at first`() {
        assertEquals(Tool.PEN, state.toolbar.tool)
        viewModel.selectTool(Tool.LASSO)
        assertEquals(Tool.LASSO, state.toolbar.tool)
    }

    @Test
    fun `the ruler button follows its setting`() {
        assertEquals(false, state.toolbar.showRulerButton)
        settings.saved.value = AppSettings(showRulerButton = true)
        assertEquals(true, state.toolbar.showRulerButton)
    }

    @Test
    fun `a dropped toolbar is saved`() {
        val position = ToolbarPosition(1f, 0.5f)
        viewModel.moveToolbar(position)

        assertEquals(position, toolbar.saved)
        assertEquals(position, state.toolbar.position)
    }

    @Test
    fun `the toolbar is shown and moves even if nothing can be read or saved`() {
        toolbar.failure = IOException("broken")
        settings.failure = IOException("broken")
        assertEquals(ToolbarUiState(position = ToolbarPosition.DEFAULT), state.toolbar)

        viewModel.moveToolbar(ToolbarPosition(1f, 1f))
        assertEquals(ToolbarPosition(1f, 1f), state.toolbar.position)
    }
}
