package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import com.anvret.androidnotes.export.FakeNotebookExporter
import com.anvret.androidnotes.ink.TEST_DEVICE_ID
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The page created at the end of a notebook, and its removal when the notebook is left. */
class NewPageTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val storage = FakeNotebookRepository()

    /** While set, the page actions wait for it. */
    private var gate: CompletableDeferred<Unit>? = null
    private val strokes = FakeStrokeRepository(storage.inkedPages)
    private val repository =
        object : NotebookRepository by storage {
            override suspend fun appendPage(notebookId: UUID): PageEdit {
                gate?.await()
                return storage.appendPage(notebookId)
            }

            override suspend fun deleteEmptyLastPages(notebookId: UUID): List<PageEdit> {
                gate?.await()
                storage.inkedPages += strokes.strokes.keys
                return storage.deleteEmptyLastPages(notebookId)
            }
        }
    private val openNotebooks = OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined))
    private val notebookId = runBlocking {
        val notebook =
            storage.createNotebook(
                title = "Notes",
                defaultFormat = PageFormat.A5,
                defaultOrientation = PageOrientation.LANDSCAPE,
                defaultBackground = PageBackground.GRID,
            )
        notebook.id
    }

    private val livePages: List<Page>
        get() = storage.allPages.value.filter { it.deletedAt == null }

    @Test
    fun `a merge finds the ink of the notebooks on screen, and only those`() {
        val oldScreen = ViewModelStore()
        val old = open(oldScreen)
        val new = open(ViewModelStore())
        assertEquals(listOf(old.session.ink, new.session.ink), openNotebooks.inks(notebookId))

        oldScreen.clear()

        assertEquals(listOf(new.session.ink), openNotebooks.inks(notebookId))
        assertTrue(openNotebooks.isOpen(notebookId))
    }

    @Test
    fun `a new page has the defaults of the notebook and is shown`() {
        val viewModel = open(ViewModelStore())
        viewModel.createPage()

        val page = livePages.last()
        assertEquals(2, livePages.size)
        assertEquals(PageFormat.A5, page.format)
        assertEquals(PageOrientation.LANDSCAPE, page.orientation)
        assertEquals(PageBackground.GRID, page.background)
        assertEquals(2, viewModel.uiState.value.currentPage)
    }

    @Test
    fun `a second page is not created before the first one`() {
        val viewModel = open(ViewModelStore())
        val writing = CompletableDeferred<Unit>().also { gate = it }
        viewModel.createPage()
        viewModel.createPage()
        writing.complete(Unit)
        assertEquals(2, livePages.size)

        viewModel.createPage()
        assertEquals(3, livePages.size)
    }

    @Test
    fun `a page that cannot be created is reported once`() {
        val viewModel = open(ViewModelStore())
        storage.failure = IOException("full")
        viewModel.createPage()
        assertEquals(PageError.STORAGE, viewModel.uiState.value.pageError)

        viewModel.onPageErrorShown()
        assertNull(viewModel.uiState.value.pageError)
        assertEquals(1, livePages.size)
    }

    @Test
    fun `leaving removes the last page if it is empty`() {
        val screen = ViewModelStore()
        open(screen).createPage()
        assertEquals(2, livePages.size)

        screen.clear()
        assertEquals(1, livePages.size)
    }

    @Test
    fun `leaving keeps the last page if it has ink`() {
        val screen = ViewModelStore()
        open(screen).createPage()
        storage.inkedPages += livePages.last().id

        screen.clear()
        assertEquals(2, livePages.size)
    }

    @Test
    fun `leaving keeps a last page written on before it was read`() {
        val screen = ViewModelStore()
        val viewModel = open(screen)
        viewModel.createPage()
        val page = livePages.last()
        strokes.loadGate = CompletableDeferred()
        val ink = viewModel.session.ink
        ink.keepLoaded(emptyList())
        ink.keepLoaded(listOf(page))
        val target = checkNotNull(ink.target(page))
        val stroke =
            ink.addWetStroke(
                target,
                StrokeTool.PEN,
                0,
                500,
                null,
                StrokePoints(IntArray(1), IntArray(1), IntArray(1)),
            )
        strokes.loadGate = null

        screen.clear()

        assertEquals(listOf(stroke?.stroke?.id), strokes.strokes[page.id]?.map { it.id })
        assertEquals(2, livePages.size)
    }

    @Test
    fun `a page that cannot be removed stays without a crash`() {
        val screen = ViewModelStore()
        open(screen).createPage()
        storage.failure = IOException("broken")

        screen.clear()
        assertEquals(2, livePages.size)
    }

    @Test
    fun `a notebook opened again before its old screen is gone keeps its page`() {
        val oldScreen = ViewModelStore()
        open(oldScreen).createPage()
        val newScreen = ViewModelStore()
        open(newScreen)

        oldScreen.clear()
        assertEquals(2, livePages.size)

        newScreen.clear()
        assertEquals(1, livePages.size)
    }

    @Test
    fun `a notebook opened again waits for the page to be removed`() {
        val oldScreen = ViewModelStore()
        open(oldScreen).createPage()
        val deleting = CompletableDeferred<Unit>().also { gate = it }
        oldScreen.clear()

        val viewModel = open(ViewModelStore())
        assertEquals(0, viewModel.uiState.value.pageCount)

        deleting.complete(Unit)
        assertEquals(1, viewModel.uiState.value.pageCount)
    }

    /** Clearing [screen] is what Android does when the user leaves the notebook. */
    private fun open(screen: ViewModelStore): NotebookViewModel {
        val factory = viewModelFactory {
            initializer {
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
                    openNotebooks,
                    FakeNotebookExporter(),
                    deviceId = { TEST_DEVICE_ID },
                    computing = Dispatchers.Unconfined,
                )
            }
        }
        return ViewModelProvider(screen, factory)[NotebookViewModel::class.java]
    }
}
