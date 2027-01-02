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
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.InkEdits
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.export.FakeNotebookExporter
import com.anvret.androidnotes.ink.TEST_DEVICE_ID
import com.anvret.androidnotes.ink.Tool
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The edits of a notebook, undone and redone from its screen. */
class UndoRedoTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val storage = FakeNotebookRepository()
    private val strokes = FakeStrokeRepository(storage.inkedPages)

    /** While set, the creation of a page waits for it. */
    private var gate: CompletableDeferred<Unit>? = null
    private val repository =
        object : NotebookRepository by storage {
            override suspend fun appendPage(notebookId: UUID): PageEdit {
                gate?.await()
                return storage.appendPage(notebookId)
            }
        }
    private val notebookId = runBlocking {
        val notebook =
            storage.createNotebook(
                title = "Notes",
                defaultFormat = PageFormat.A4,
                defaultOrientation = PageOrientation.PORTRAIT,
                defaultBackground = PageBackground.LINED,
            )
        repeat(8) { storage.appendPage(notebook.id) }
        notebook.id
    }
    private val pages = storage.allPages.value

    // Lazy, because the main thread is only replaced once the test starts.
    private val viewModel by lazy {
        NotebookViewModel(
                notebookId,
                repository,
                FakeThumbnailRepository(),
                FakeSettingsRepository(),
                FakeToolbarRepository(),
                FakeToolSettingsRepository(),
                strokes,
                FakeAssetRepository(),
                FakeImageImporter(),
                OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined)),
                FakeNotebookExporter(),
                deviceId = { TEST_DEVICE_ID },
                computing = Dispatchers.Unconfined,
            )
            .apply { session.viewport.resize(2400, 1600, 10.0) }
    }

    private val session
        get() = viewModel.session

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `strokes are pasted from the page menu, on another page, then undone and redone`() {
        writeAndCopy()
        viewModel.openPageMenu(pages[1], xPx = 1_200f, yPx = 900f)
        assertTrue(checkNotNull(state.pageMenu).canPaste)
        viewModel.selectTool(Tool.PEN)
        viewModel.paste()

        assertNull(state.pageMenu)
        val pasted = strokes.strokes.getValue(pages[1].id).single()
        assertEquals(pasted.id, session.selection.selected?.strokes?.single()?.stroke?.id)
        assertTrue(state.hasSelection)
        assertEquals("to move it", Tool.LASSO, state.toolbar.tool)
        viewModel.undo()
        assertEquals(0, strokes.strokes.getValue(pages[1].id).count { it.deletedAt == null })
        assertFalse(state.hasSelection)
        viewModel.redo()
        assertEquals(1, strokes.strokes.getValue(pages[1].id).count { it.deletedAt == null })
    }

    @Test
    fun `nothing to paste before a copy`() {
        viewModel.openPageMenu(pages[0], 0f, 0f)
        assertFalse(checkNotNull(state.pageMenu).canPaste)
        viewModel.paste()
        assertTrue(pages[0].id !in strokes.strokes)
    }

    @Test
    fun `a paste on a page being read waits, and is refused if it is read-only`() {
        writeAndCopy()
        for (reason in listOf(null, ReadOnlyReason.UNREADABLE)) {
            val page = if (reason == null) pages[1] else pages[2]
            if (reason != null) strokes.readOnlyPages[page.id] = reason
            session.ink.keepLoaded(emptyList())
            strokes.loadGate = CompletableDeferred()
            session.ink.keepLoaded(listOf(page))
            viewModel.selectTool(Tool.PEN)
            viewModel.openPageMenu(page, 1_200f, 900f)
            viewModel.paste()
            assertTrue(page.id !in strokes.strokes)
            strokes.loadGate?.complete(Unit)
            strokes.loadGate = null
            assertEquals(if (reason == null) 1 else null, strokes.strokes[page.id]?.size)
            assertEquals(if (reason == null) null else PageError.NOT_WRITABLE, state.pageError)
            assertEquals(if (reason == null) Tool.LASSO else Tool.PEN, state.toolbar.tool)
        }
    }

    /** One stroke on the first page. */
    private fun writeAndCopy() {
        session.onViewportChanged()
        val points =
            StrokePoints(intArrayOf(20_000, 60_000), intArrayOf(40_000, 40_000), IntArray(2))
        val target = checkNotNull(session.ink.target(pages[0]))
        session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, points)
        val ink = checkNotNull(session.ink.pageInk(pages[0].id))
        session.selection.select(pages[0], ink.strokes)
        viewModel.copySelection()
    }

    @Test
    fun `every page action can be undone and redone`() {
        val id = pages[2].id
        val actions =
            listOf<() -> Unit>(
                { viewModel.createPage() },
                { viewModel.insertPageBefore(id) },
                { viewModel.insertPageAfter(id) },
                { viewModel.duplicatePage(id) },
                { viewModel.movePage(id, afterPageId = pages[7].id) },
                { viewModel.setPageBackground(id, PageBackground.GRID) },
                { viewModel.setPageFormat(id, PageFormat.A5, PageOrientation.LANDSCAPE) },
                { viewModel.deletePage(id) },
            )
        val steps = mutableListOf(content())
        for (action in actions) {
            action()
            steps += content()
        }
        assertEquals("every action did something", steps.size, steps.toSet().size)
        assertButtons(canUndo = true, canRedo = false)

        for (step in steps.dropLast(1).reversed()) {
            viewModel.undo()
            assertEquals(step, content())
        }
        assertButtons(canUndo = false, canRedo = true)
        for (step in steps.drop(1)) {
            viewModel.redo()
            assertEquals(step, content())
        }
        assertButtons(canUndo = true, canRedo = false)
        assertNull(state.pageError)
    }

    @Test
    fun `an undo that fails is shown and can be tried again`() {
        viewModel.deletePage(pages[1].id)
        storage.failure = IOException("full")
        viewModel.undo()
        assertEquals(PageError.STORAGE, state.pageError)
        assertButtons(canUndo = true, canRedo = false)

        storage.failure = null
        viewModel.undo()
        assertEquals(ids(pages), ids(session.pages))
        assertButtons(canUndo = false, canRedo = true)
    }

    @Test
    fun `an undo asked while a page is being created removes that page`() {
        viewModel.setPageBackground(pages[0].id, PageBackground.GRID)
        val creating = CompletableDeferred<Unit>().also { gate = it }
        viewModel.createPage()
        viewModel.undo()
        assertEquals(PageBackground.GRID, session.pages[0].background)

        creating.complete(Unit)

        assertEquals(ids(pages), ids(session.pages))
        assertEquals(PageBackground.GRID, session.pages[0].background)
        assertButtons(canUndo = true, canRedo = true)
    }

    @Test
    fun `a created page that has ink goes away and comes back`() {
        viewModel.createPage()
        val created = session.pages.last()
        storage.inkedPages += created.id

        viewModel.undo()
        assertEquals(ids(pages), ids(session.pages))
        viewModel.redo()
        assertEquals(created.id, session.pages.last().id)
        assertNull(state.pageError)
    }

    @Test
    fun `the page of an edit off screen is scrolled to`() {
        viewModel.setPageBackground(pages[5].id, PageBackground.GRID)
        assertEquals(1, state.currentPage)
        viewModel.undo()
        assertEquals(6, state.currentPage)

        viewModel.deletePage(pages[7].id)
        session.showPage(pages[0].id)
        viewModel.undo()
        assertEquals("restored", 8, state.currentPage)

        session.showPage(pages[0].id)
        viewModel.redo()
        assertEquals("deleted again: the next one", pages[8].id, currentPageId())
    }

    @Test
    fun `a page moved back off screen is scrolled to`() {
        viewModel.movePage(pages[6].id, afterPageId = null)
        // The moved page is on screen, but not the page being read.
        session.showPage(pages[6].id)
        session.viewport.scrollBy(0f, session.viewport.pageTopPx(1) - 700f)
        session.onViewportChanged()
        assertEquals(2, state.currentPage)

        viewModel.undo()

        assertEquals(ids(pages), ids(session.pages))
        assertEquals(pages[6].id, currentPageId())
    }

    @Test
    fun `an undone move does not come back in the thumbnail view`() {
        viewModel.movePage(pages[0].id, afterPageId = pages[3].id)
        viewModel.undo()
        viewModel.openPageOverview()
        assertEquals(ids(pages), state.pageOverview?.let { ids(it.pages) })
    }

    @Test
    fun `an undo closes the page menu`() {
        viewModel.setPageBackground(pages[0].id, PageBackground.GRID)
        viewModel.openPageMenu(session.pages[0], 0f, 0f)
        viewModel.undo()
        assertNull(state.pageMenu)
    }

    @Test
    fun `the only page is never deleted`() {
        for (page in pages) viewModel.deletePage(page.id)
        assertEquals(listOf(pages.last().id), ids(session.pages))

        repeat(8) { viewModel.undo() }
        assertEquals(ids(pages), ids(session.pages))
        assertButtons(canUndo = false, canRedo = true)
    }

    @Test
    fun `an edit on ink joins the history and only changes tombstones`() {
        val page = pages[4]
        val drawn = stroke(1)
        strokes.strokes[page.id] = listOf(drawn)
        runBlocking { session.history.perform { InkEdit(page, added = listOf(drawn.id)) } }

        viewModel.undo()
        assertTrue(strokes.strokes.getValue(page.id).single().deletedAt != null)
        assertEquals(5, state.currentPage)

        viewModel.redo()
        val restored = strokes.strokes.getValue(page.id).single()
        assertEquals(drawn, restored.copy(updatedAt = drawn.updatedAt))
    }

    @Test
    fun `an edit on the ink of two pages is undone on both`() {
        val edited = listOf(pages[3], pages[4])
        for ((index, page) in edited.withIndex()) {
            strokes.strokes[page.id] = listOf(stroke(index + 1).withDeletedAt(1, now = 1))
        }
        val edits = edited.mapIndexed { i, page ->
            InkEdit(page, deleted = listOf(stroke(i + 1).id))
        }
        runBlocking { session.history.perform { InkEdits(edits) } }

        viewModel.undo()
        assertTrue(edited.all { strokes.strokes.getValue(it.id).single().deletedAt == null })
        assertEquals(4, state.currentPage)

        viewModel.redo()
        assertTrue(edited.all { strokes.strokes.getValue(it.id).single().deletedAt != null })
    }

    @Test
    fun `a stroke and a page action are undone in the order they were made`() {
        viewModel.setPageBackground(pages[0].id, PageBackground.GRID)
        val target = checkNotNull(session.ink.target(pages[0]))
        session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, stroke(1).points)

        viewModel.undo()
        assertTrue(strokes.strokes.getValue(pages[0].id).single().deletedAt != null)
        assertEquals(PageBackground.GRID, session.pages[0].background)
        viewModel.undo()
        assertEquals(PageBackground.LINED, session.pages[0].background)
    }

    @Test
    fun `a stroke finished on a page deleted meanwhile is saved and can be undone`() {
        val target = checkNotNull(session.ink.target(pages[0]))
        viewModel.deletePage(pages[0].id)
        val drawn = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, stroke(1).points)
        assertEquals(listOf(drawn?.stroke), strokes.strokes[pages[0].id])

        viewModel.undo()
        assertTrue(strokes.strokes.getValue(pages[0].id).single().deletedAt != null)
        viewModel.undo()
        assertEquals(pages[0].id, session.pages[0].id)
        assertNull(state.pageError)
    }

    @Test
    fun `the bar of the selection deletes it, and an undo brings the strokes back`() {
        val target = checkNotNull(session.ink.target(pages[0]))
        val drawn = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, stroke(1).points)
        session.selection.select(pages[0], listOfNotNull(drawn))
        assertTrue(state.hasSelection)

        viewModel.deleteSelection()
        assertFalse(state.hasSelection)
        assertTrue(strokes.strokes.getValue(pages[0].id).single().deletedAt != null)
        viewModel.undo()
        assertNull(strokes.strokes.getValue(pages[0].id).single().deletedAt)
        assertFalse(state.hasSelection)

        viewModel.selectTool(Tool.LASSO)
        session.selection.select(
            pages[0],
            checkNotNull(session.ink.pageInk(pages[0].id)).strokes,
        )
        viewModel.selectTool(Tool.LASSO)
        assertTrue("already the tool", state.hasSelection)
        viewModel.selectTool(Tool.ERASER)
        assertFalse(state.hasSelection)
    }

    private fun assertButtons(canUndo: Boolean, canRedo: Boolean) {
        assertEquals("undo", canUndo, state.toolbar.canUndo)
        assertEquals("redo", canRedo, state.toolbar.canRedo)
    }

    private fun currentPageId() = session.pages[state.currentPage - 1].id

    private fun ids(pages: List<Page>) = pages.map { it.id }

    private fun content() =
        session.pages.map { listOf(it.id, it.format, it.orientation, it.background) }
}
