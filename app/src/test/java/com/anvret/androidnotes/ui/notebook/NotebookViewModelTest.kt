package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeToolSettingsRepository
import com.anvret.androidnotes.data.FakeToolbarRepository
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import com.anvret.androidnotes.model.ToolbarPosition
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
    private val settings = FakeSettingsRepository()
    private val toolbar = FakeToolbarRepository(ToolbarPosition(0.2f, 0.9f))
    private val tools = FakeToolSettingsRepository()
    private val viewModel by lazy {
        NotebookViewModel(notebookId, repository, settings, toolbar, tools)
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
    fun `a change of the tools is saved, shown and given to the ink`() {
        val change = { all: ToolSettings ->
            all.withBrush(StrokeTool.HIGHLIGHTER) { it.withFavoriteWidth(1, 6_000) }
        }
        val changed = change(ToolSettings())
        viewModel.changeToolSettings(change)

        assertEquals(changed, tools.saved)
        assertEquals(changed, state.toolbar.toolSettings)
        assertEquals(changed, viewModel.session.toolSettings)
    }

    @Test
    fun `the saved tools are read when the notebook opens`() {
        tools.saved = ToolSettings().withBrush(StrokeTool.PEN) { it.copy(width = 1_234) }

        assertEquals(tools.saved, state.toolbar.toolSettings)
        assertEquals(tools.saved, viewModel.session.toolSettings)
    }

    @Test
    fun `favorites that could not be read are not replaced by the defaults`() {
        val mine = ToolSettings().withBrush(StrokeTool.PEN) { it.withFavoriteColor(0, -1) }
        tools.saved = mine
        tools.failure = IOException("broken")
        assertEquals(ToolSettings(), state.toolbar.toolSettings)

        tools.failure = null
        viewModel.changeToolSettings { all ->
            all.withBrush(StrokeTool.PEN) { it.copy(width = 800) }
        }

        assertEquals(mine.withBrush(StrokeTool.PEN) { it.copy(width = 800) }, tools.saved)
    }

    @Test
    fun `fewer favorites hide the last ones without losing them`() {
        settings.saved.value = AppSettings(favoriteCount = 6)
        viewModel.changeToolSettings { all ->
            all.withBrush(StrokeTool.PEN) { it.withFavoriteColor(5, -1) }
        }

        settings.saved.value = AppSettings(favoriteCount = 2)
        assertEquals(2, state.toolbar.favoriteCount)
        viewModel.changeToolSettings { all ->
            all.withBrush(StrokeTool.PEN) { it.withFavoriteColor(0, -2) }
        }
        settings.saved.value = AppSettings(favoriteCount = 6)

        assertEquals(6, state.toolbar.favoriteCount)
        assertEquals(-1, state.toolbar.toolSettings.pen.favoriteColors[5])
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
        tools.failure = IOException("broken")
        assertEquals(ToolbarUiState(position = ToolbarPosition.DEFAULT), state.toolbar)

        viewModel.moveToolbar(ToolbarPosition(1f, 1f))
        assertEquals(ToolbarPosition(1f, 1f), state.toolbar.position)

        viewModel.changeToolSettings { all ->
            all.withBrush(StrokeTool.PEN) { it.copy(width = 800) }
        }
        assertEquals(800, state.toolbar.toolSettings.pen.width)
    }
}
