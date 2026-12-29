package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeThumbnailRepository
import com.anvret.androidnotes.data.FakeToolbarRepository
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.PageEdit
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.ToolbarPosition
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NotebookViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val notebookId = UUID.randomUUID()
    private val pages = testPages(9, notebookId)
    private val repository =
        FakeNotebookRepository().apply {
            allNotebooks.value = listOf(testNotebook(notebookId))
            allPages.value = pages + testPages(3)
        }
    private val settings = FakeSettingsRepository()
    private val toolbar = FakeToolbarRepository(ToolbarPosition(0.2f, 0.9f))
    private val viewModel by lazy { viewModelOf(repository) }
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

    @Test
    fun `the thumbnail view shows the pages while it is open`() {
        assertNull(state.pageOverview)

        viewModel.openPageOverview()
        assertEquals(PageOverviewUiState(pages, pages[0].id), state.pageOverview)

        repository.allPages.value = pages.drop(1)
        assertEquals(PageOverviewUiState(pages.drop(1), pages[1].id), state.pageOverview)

        viewModel.closePageOverview()
        assertNull(state.pageOverview)
    }

    @Test
    fun `a page chosen in the thumbnail view is scrolled to`() {
        viewModel.session.viewport.resize(2400, 1600, 10.0)
        viewModel.openPageOverview()

        viewModel.openPage(pages[5].id)

        assertNull(state.pageOverview)
        assertEquals(6, state.currentPage)
    }

    @Test
    fun `a moved page is saved in its new place`() {
        viewModel.openPageOverview()

        viewModel.movePage(pages[0].id, afterPageId = pages[2].id)

        val expected = ids(listOf(pages[1], pages[2], pages[0]) + pages.drop(3))
        assertEquals(expected, ids(viewModel.session.pages))
        assertEquals(expected, shownIds(viewModel))
    }

    @Test
    fun `a moved page never goes back while the new order is on its way`() {
        val slow = SlowRepository(repository, pages)
        val viewModel = viewModelOf(slow)
        val moved = ids(listOf(pages[8]) + pages.dropLast(1))
        viewModel.openPageOverview()

        viewModel.movePage(pages[8].id, afterPageId = null)
        assertEquals("while it is saved", moved, shownIds(viewModel))

        slow.canMove.complete(Unit)
        assertEquals("saved, before the new list", moved, shownIds(viewModel))

        val saved = repository.allPages.value.filter { it.notebookId == notebookId }
        slow.pages.value = saved.sortedBy { it.orderKey }
        assertEquals("with the new list", moved, shownIds(viewModel))

        // The move is over: it does not win over later changes.
        slow.pages.value = pages.map { it.copy(updatedAt = Long.MAX_VALUE) }
        assertEquals(ids(pages), shownIds(viewModel))
    }

    @Test
    fun `a move that fails is taken back, with a message`() {
        viewModel.openPageOverview()
        repository.failure = IOException("full")

        viewModel.movePage(pages[0].id, afterPageId = pages[8].id)

        assertEquals(ids(pages), shownIds(viewModel))
        assertTrue(state.pageMoveFailed)
        viewModel.onPageMoveErrorShown()
        assertFalse(state.pageMoveFailed)
    }

    private fun viewModelOf(repository: NotebookRepository) =
        NotebookViewModel(notebookId, repository, FakeThumbnailRepository(), settings, toolbar)

    private fun shownIds(viewModel: NotebookViewModel) =
        viewModel.uiState.value.pageOverview?.let { ids(it.pages) }

    private fun ids(pages: List<Page>) = pages.map { it.id }

    private fun testNotebook(id: UUID) =
        Notebook(
            id = id,
            title = "Notes",
            defaultFormat = PageFormat.A4,
            defaultOrientation = PageOrientation.PORTRAIT,
            defaultBackground = PageBackground.LINED,
            createdAt = 0,
            updatedAt = 0,
            deletedAt = null,
            deviceId = UUID.randomUUID(),
        )

    /** Moves wait for [canMove], and [pages] only changes when the test says so. */
    private class SlowRepository(
        private val repository: NotebookRepository,
        initialPages: List<Page>,
    ) : NotebookRepository by repository {
        val canMove = CompletableDeferred<Unit>()
        val pages = MutableStateFlow(initialPages)

        override fun pages(notebookId: UUID): Flow<List<Page>> = pages

        override suspend fun movePage(pageId: UUID, afterPageId: UUID?): PageEdit? {
            canMove.await()
            return repository.movePage(pageId, afterPageId)
        }
    }
}
