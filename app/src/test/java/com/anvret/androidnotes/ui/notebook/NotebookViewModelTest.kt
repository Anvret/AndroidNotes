package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeAssetRepository
import com.anvret.androidnotes.data.FakeImageImporter
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.FakeThumbnailRepository
import com.anvret.androidnotes.data.FakeToolSettingsRepository
import com.anvret.androidnotes.data.FakeToolbarRepository
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.export.ExportException
import com.anvret.androidnotes.export.ExportStep
import com.anvret.androidnotes.export.FakeNotebookExporter
import com.anvret.androidnotes.ink.TEST_DEVICE_ID
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ToolSettings
import com.anvret.androidnotes.model.ToolbarPosition
import com.anvret.androidnotes.ui.export.PdfExportError
import com.anvret.androidnotes.ui.export.PdfExportUiState
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
    private val tools = FakeToolSettingsRepository()
    private val exporter = FakeNotebookExporter()
    private val strokes = FakeStrokeRepository(repository.inkedPages)
    private val openNotebooks = OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined))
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
    fun `a page that a merge adds during a touch is counted at its end`() {
        val ink = viewModel.session.ink
        val added = testPages(10, notebookId).last()
        ink.touches.start()
        ink.expectPage(added)
        repository.allPages.value += added
        assertEquals(9, state.pageCount)

        ink.touches.end()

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
    fun `the stylus follows the chosen tool`() {
        assertEquals(Tool.PEN, viewModel.session.tool)
        viewModel.selectTool(Tool.HIGHLIGHTER)
        assertEquals(Tool.HIGHLIGHTER, viewModel.session.tool)
    }

    @Test
    fun `the toolbar shows the tool of a button, then the last one chosen`() {
        viewModel.session.tools.updateButtons(eraser = true, lasso = false)
        assertEquals(Tool.ERASER, state.toolbar.tool)
        viewModel.selectTool(Tool.HIGHLIGHTER)
        assertEquals("still held", Tool.ERASER, state.toolbar.tool)
        viewModel.session.tools.updateButtons(eraser = false, lasso = false)
        assertEquals(Tool.HIGHLIGHTER, state.toolbar.tool)
    }

    @Test
    fun `the buttons follow their setting, even while the notebook is open`() {
        val tools = viewModel.session.tools
        assertEquals(StylusButtonMode.HOLD, tools.mode)
        settings.saved.value = AppSettings(stylusButtonMode = StylusButtonMode.PRESS)
        tools.updateButtons(eraser = true, lasso = false)
        tools.updateButtons(eraser = false, lasso = false)
        assertEquals(Tool.ERASER, state.toolbar.tool)
    }

    @Test
    fun `a message stays while ink cannot be written`() {
        assertFalse(state.hasUnsavedInk)
        strokes.unsavedPages.value = setOf(pages[3].id)
        assertTrue(state.hasUnsavedInk)
        strokes.unsavedPages.value = emptySet()
        assertFalse(state.hasUnsavedInk)
    }

    @Test
    fun `a read-only page says so while it is being read`() {
        strokes.readOnlyPages[pages[8].id] = ReadOnlyReason.UNREADABLE
        val session = viewModel.session
        session.viewport.resize(2400, 1600, 10.0)
        session.onViewportChanged()
        assertNull(state.readOnly)

        session.showPage(pages[8].id)
        assertEquals(ReadOnlyReason.UNREADABLE, state.readOnly)
        session.showPage(pages[0].id)
        assertNull(state.readOnly)
    }

    @Test
    fun `the journals are merged when the app goes to the background`() {
        viewModel.session.viewport.resize(2400, 1600, 10.0)
        viewModel.session.onViewportChanged()
        viewModel.onStop()
        assertEquals(pages.take(3).map { it.id }.toSet(), strokes.compactedPages.toSet())
    }

    @Test
    fun `the ruler button follows its setting`() {
        assertEquals(false, state.toolbar.showRulerButton)
        settings.saved.value = AppSettings(showRulerButton = true)
        assertEquals(true, state.toolbar.showRulerButton)
    }

    @Test
    fun `the ruler is shown and hidden by its button, and goes away with it`() {
        settings.saved.value = AppSettings(showRulerButton = true)
        viewModel.showRuler(true)
        assertTrue(state.toolbar.isRulerShown && viewModel.session.ruler.isShown)
        viewModel.showRuler(false)
        assertFalse(state.toolbar.isRulerShown || viewModel.session.ruler.isShown)

        viewModel.showRuler(true)
        settings.saved.value = AppSettings(showRulerButton = false)
        assertFalse(state.toolbar.isRulerShown || viewModel.session.ruler.isShown)
    }

    @Test
    fun `scribbling to erase follows its setting, on by default`() {
        assertEquals(true, viewModel.session.scribbleToErase)
        val shown = state
        settings.saved.value = AppSettings(scribbleToErase = false)
        assertEquals(false, viewModel.session.scribbleToErase)
        assertEquals("nothing to recompose", shown, state)
    }

    @Test
    fun `scribbling never erases when its setting cannot be read`() {
        settings.failure = IOException("broken")
        assertEquals(false, viewModel.session.scribbleToErase)
    }

    @Test
    fun `settings that could not be read apply once the notebook is shown again`() {
        settings.failure = IOException("broken")
        viewModel.onStart()
        assertFalse(viewModel.session.scribbleToErase)

        // Fixed and changed in the settings screen.
        settings.failure = null
        settings.saved.value = AppSettings(favoriteCount = 6, showRulerButton = true)
        viewModel.onStart()
        assertTrue(viewModel.session.scribbleToErase && state.toolbar.showRulerButton)
        assertEquals(6, state.toolbar.favoriteCount)

        settings.saved.value = AppSettings(favoriteCount = 2)
        assertEquals("still followed", 2, state.toolbar.favoriteCount)
    }

    @Test
    fun `leaving ends the gestures, then the notebook is found again as it was`() {
        val session = viewModel.session
        var ended = 0
        session.onFinishGestures = { ended++ }
        session.viewport.resize(1000, 1000, 5.0)
        session.showPage(pages[5].id)
        viewModel.selectTool(Tool.HIGHLIGHTER)
        viewModel.insertPageAfter(pages[5].id)
        val shown = state
        val top = session.viewport.yMmAt(0f)
        assertTrue(shown.toolbar.canUndo)

        viewModel.onLeaving()
        assertEquals(1, ended)
        session.onFinishGestures = null
        viewModel.onStop()
        settings.saved.value = AppSettings(stylusButtonMode = StylusButtonMode.PRESS)
        viewModel.onStart()

        assertEquals(shown, state)
        assertEquals(top, session.viewport.yMmAt(0f), 0.0)
        assertEquals(StylusButtonMode.PRESS, session.tools.mode)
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

    @Test
    fun `the menu of an empty page allows everything`() {
        viewModel.openPageMenu(pages[2], 30f, 40f)

        val menu = state.pageMenu!!
        val expected = PageMenuUiState(pages[2], 3, 30f, 40f, canChangeFormat = true)
        assertEquals(expected.copy(openingId = menu.openingId), menu)
        viewModel.closePageMenu()
        assertNull(state.pageMenu)
    }

    @Test
    fun `the format cannot change once the page has ink, or if that cannot be read`() {
        repository.inkedPages += pages[2].id
        viewModel.openPageMenu(pages[2], 0f, 0f)
        assertEquals(false, state.pageMenu?.canChangeFormat)

        strokes.failure = IOException("broken")
        viewModel.openPageMenu(pages[3], 0f, 0f)
        assertEquals(false, state.pageMenu?.canChangeFormat)
    }

    @Test
    fun `the only page cannot be deleted`() {
        val page = testPages(1, notebookId).single()
        repository.allPages.value = listOf(page)
        viewModel.openPageMenu(page, 0f, 0f)
        assertEquals(false, state.pageMenu?.canDelete)
    }

    @Test
    fun `an open menu follows the pages, and closes when its page is gone`() {
        viewModel.openPageMenu(pages[2], 0f, 0f)
        repository.allPages.value = pages.drop(1)
        assertEquals(2, state.pageMenu?.pageNumber)

        repository.allPages.value = listOf(pages[2])
        assertEquals(false, state.pageMenu?.canDelete)

        repository.allPages.value = pages - pages[2]
        assertNull(state.pageMenu)
    }

    @Test
    fun `inserted and duplicated pages are shown`() {
        val session = viewModel.session
        session.viewport.resize(2400, 1600, 10.0)

        viewModel.openPageMenu(pages[4], 0f, 0f)
        viewModel.insertPageAfter(pages[4].id)
        assertNull(state.pageMenu)
        assertEquals(10, state.pageCount)
        assertEquals(6, state.currentPage)
        assertFalse(session.pages[5] in pages)

        viewModel.insertPageBefore(pages[0].id)
        assertEquals(1, state.currentPage)
        assertEquals(pages[0], session.pages[1])

        viewModel.setPageBackground(pages[8].id, PageBackground.DOTTED)
        viewModel.duplicatePage(pages[8].id)
        assertEquals(12, state.pageCount)
        assertEquals(12, state.currentPage)
        assertEquals(PageBackground.DOTTED, session.pages[11].background)
    }

    @Test
    fun `the other page actions change the page`() {
        val id = pages[1].id
        viewModel.setPageFormat(id, PageFormat.A5, PageOrientation.LANDSCAPE)
        viewModel.setPageBackground(id, PageBackground.GRID)

        val changed = viewModel.session.pages[1]
        assertEquals(PageFormat.A5, changed.format)
        assertEquals(PageOrientation.LANDSCAPE, changed.orientation)
        assertEquals(PageBackground.GRID, changed.background)

        viewModel.deletePage(id)
        assertTrue(viewModel.session.pages.none { it.id == id })
        assertNull(state.pageError)
    }

    @Test
    fun `a refused or failed page action is shown once`() {
        repository.inkedPages += pages[0].id
        viewModel.setPageFormat(pages[0].id, PageFormat.A5, PageOrientation.PORTRAIT)
        assertEquals(PageError.HAS_INK, state.pageError)

        viewModel.onPageErrorShown()
        assertNull(state.pageError)

        viewModel.deletePage(UUID.randomUUID())
        assertEquals(PageError.MISSING, state.pageError)

        repository.failure = IOException("disk full")
        viewModel.duplicatePage(pages[0].id)
        assertEquals(PageError.STORAGE, state.pageError)
        assertEquals(pages, viewModel.session.pages)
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
    fun `the thumbnail of a page is in the theme asked for`() = runBlocking {
        val light = viewModel.thumbnail(pages[1], PageTheme.LIGHT).first()
        val dark = viewModel.thumbnail(pages[1], PageTheme.DARK).first()

        assertEquals("${pages[1].id}", light.decodeToString())
        assertEquals("${pages[1].id} dark", dark.decodeToString())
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
        assertEquals(PageError.STORAGE, state.pageError)
        viewModel.onPageErrorShown()
        assertNull(state.pageError)
    }

    @Test
    fun `the page of the menu is exported, and its result is shown until it is closed`() {
        viewModel.openPageMenu(pages[3], 0f, 0f)

        viewModel.exportPage(pages[3].id)
        assertNull(state.pageMenu)
        assertEquals(PdfExportUiState.Running(), state.export)
        assertEquals(notebookId to pages[3].id, exporter.requests.single())

        exporter.steps.trySend(ExportStep.Drawing(0, 1))
        assertEquals(PdfExportUiState.Running(0, 1), state.export)
        exporter.steps.trySend(ExportStep.Done("content://a"))
        assertEquals(PdfExportUiState.Saved("content://a"), state.export)

        viewModel.closeExport()
        assertNull(state.export)
    }

    @Test
    fun `an export waits for the end of the read of its page`() {
        val gate = CompletableDeferred<Unit>()
        strokes.loadGate = gate
        val session = viewModel.session
        session.viewport.resize(2400, 1600, 10.0)
        session.onViewportChanged()

        viewModel.exportPage(pages[0].id)
        assertEquals(emptyList<Any>(), exporter.requests)

        gate.complete(Unit)
        assertEquals(notebookId to pages[0].id, exporter.requests.single())
    }

    @Test
    fun `an unreadable page is named in the message`() {
        viewModel.exportPage(pages[3].id)
        exporter.steps.close(ExportException(ExportException.Reason.PAGE_READ_ONLY, 4))

        assertEquals(
            PdfExportUiState.Failed(PdfExportError.PAGE_READ_ONLY, pageNumber = 4),
            state.export,
        )
    }

    private fun viewModelOf(repository: NotebookRepository) =
        NotebookViewModel(
            notebookId,
            repository,
            FakeThumbnailRepository(),
            settings,
            toolbar,
            tools,
            strokes,
            FakeAssetRepository(),
            FakeImageImporter(),
            openNotebooks,
            exporter,
            deviceId = { TEST_DEVICE_ID },
            computing = Dispatchers.Unconfined,
        )

    private fun shownIds(viewModel: NotebookViewModel) =
        viewModel.uiState.value.pageOverview?.let { ids(it.pages) }

    private fun ids(pages: List<Page>) = pages.map { it.id }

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

private fun testNotebook(id: UUID) =
    Notebook(
        id = id,
        title = "Maths",
        defaultFormat = PageFormat.A4,
        defaultOrientation = PageOrientation.PORTRAIT,
        defaultBackground = PageBackground.LINED,
        createdAt = 0,
        updatedAt = 0,
        deletedAt = null,
        deviceId = UUID.randomUUID(),
    )
