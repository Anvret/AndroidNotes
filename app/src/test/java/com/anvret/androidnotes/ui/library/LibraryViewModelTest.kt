package com.anvret.androidnotes.ui.library

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeThumbnailRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.export.ExportStep
import com.anvret.androidnotes.export.FakeNotebookExporter
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.ui.export.PdfExportError
import com.anvret.androidnotes.ui.export.PdfExportUiState
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val repository = FakeNotebookRepository()
    private val settingsRepository = FakeSettingsRepository()
    private val exporter = FakeNotebookExporter()
    private val openNotebooks = OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined))
    private val viewModel by lazy {
        LibraryViewModel(
            repository,
            settingsRepository,
            FakeThumbnailRepository(),
            exporter,
            openNotebooks,
        )
    }

    private val state
        get() = viewModel.uiState.value

    private val titles
        get() = state.notebooks?.map { it.title }

    @Test
    fun `an empty library is loaded, not loading`() {
        assertEquals(LibraryUiState(notebooks = emptyList()), state)
    }

    @Test
    fun `a new notebook has the chosen defaults and a trimmed title`() {
        viewModel.createNotebook(
            " Maths ",
            PageFormat.A5,
            PageOrientation.LANDSCAPE,
            PageBackground.GRID,
        )

        val notebook = state.notebooks!!.single()
        assertEquals("Maths", notebook.title)
        assertEquals(PageFormat.A5, notebook.defaultFormat)
        assertEquals(PageOrientation.LANDSCAPE, notebook.defaultOrientation)
        assertEquals(PageBackground.GRID, notebook.defaultBackground)
    }

    @Test
    fun `an export shows its progress, then its file`() {
        create("Maths")

        viewModel.exportNotebook(idOf("Maths"))
        assertEquals(PdfExportUiState.Running(), state.export)
        assertEquals(idOf("Maths") to null, exporter.requests.single())

        exporter.steps.trySend(ExportStep.Drawing(2, 5))
        assertEquals(PdfExportUiState.Running(2, 5), state.export)
        exporter.steps.trySend(ExportStep.Writing)
        assertEquals(PdfExportUiState.Running(isWriting = true), state.export)
        exporter.steps.trySend(ExportStep.Done(File("a.pdf")))
        assertEquals(PdfExportUiState.Ready(File("a.pdf")), state.export)
    }

    @Test
    fun `a cancelled export shows nothing more, and another one can start`() {
        create("Maths")
        viewModel.exportNotebook(idOf("Maths"))
        // Tapped twice: a single export.
        viewModel.exportNotebook(idOf("Maths"))
        assertEquals(1, exporter.requests.size)

        viewModel.closeExport()
        exporter.steps.trySend(ExportStep.Drawing(2, 5))

        assertTrue(exporter.isCancelled)
        assertNull(state.export)
        viewModel.exportNotebook(idOf("Maths"))
        assertEquals(2, exporter.requests.size)
    }

    @Test
    fun `an export that fails says so until it is closed`() {
        create("Maths")
        viewModel.exportNotebook(idOf("Maths"))

        exporter.steps.close(IOException("full"))

        assertEquals(PdfExportUiState.Failed(PdfExportError.STORAGE), state.export)
        viewModel.closeExport()
        assertNull(state.export)
    }

    @Test
    fun `an export waits for the last strokes of a notebook just left`() {
        create("Maths")
        val id = idOf("Maths")
        val saved = CompletableDeferred<Unit>()
        openNotebooks.open(id)

        // The library can be used before the notebook is closed.
        viewModel.exportNotebook(id)
        assertEquals(emptyList<Any>(), exporter.requests)
        openNotebooks.close(id) { saved.await() }
        assertEquals(emptyList<Any>(), exporter.requests)

        saved.complete(Unit)
        assertEquals(1, exporter.requests.size)
    }

    @Test
    fun `a renamed notebook comes first`() {
        create("Maths")
        create("Physics")
        assertEquals(listOf("Physics", "Maths"), titles)

        viewModel.renameNotebook(idOf("Maths"), " Algebra ")

        assertEquals(listOf("Algebra", "Physics"), titles)
    }

    @Test
    fun `a blank title does not rename`() {
        create("Maths")

        viewModel.renameNotebook(idOf("Maths"), "  ")

        assertEquals(listOf("Maths"), titles)
    }

    @Test
    fun `a deleted notebook goes to the trash`() {
        create("Maths")

        viewModel.deleteNotebook(idOf("Maths"))

        assertEquals(emptyList<String>(), titles)
        assertTrue(repository.allNotebooks.value.single().deletedAt != null)
    }

    @Test
    fun `a failed action is reported and changes nothing`() {
        create("Maths")
        val id = idOf("Maths")
        repository.failure = IOException("disk full")

        val actions =
            mapOf(
                LibraryError.CREATE to { create("Physics") },
                LibraryError.RENAME to { viewModel.renameNotebook(id, "Algebra") },
                LibraryError.DELETE to { viewModel.deleteNotebook(id) },
            )
        actions.forEach { (error, action) ->
            action()

            assertEquals(error, state.error)
            assertEquals(listOf("Maths"), titles)
            viewModel.onErrorShown()
            assertNull(state.error)
        }
    }

    @Test
    fun `a library that cannot be read can be loaded again`() {
        repository.failure = IOException("unreadable")
        assertTrue(state.loadFailed)

        repository.failure = null
        viewModel.load()

        assertFalse(state.loadFailed)
        assertEquals(emptyList<String>(), titles)
    }

    @Test
    fun `the defaults of new notebooks follow the settings`() = runTest {
        assertEquals(PageFormat.A4, state.settings.defaultFormat)

        settingsRepository.update { it.copy(defaultFormat = PageFormat.A5) }

        assertEquals(PageFormat.A5, state.settings.defaultFormat)
    }

    @Test
    fun `settings that cannot be read do not block the library`() {
        settingsRepository.failure = IOException("unreadable")

        create("Maths")

        assertEquals(listOf("Maths"), titles)
        assertNull(state.error)
    }

    @Test
    fun `the thumbnail of a notebook is always its first page`() = runTest {
        val notebookId = UUID.randomUUID()
        val pages = testPages(3, notebookId)
        repository.allPages.value = pages.drop(1) + testPages(1)
        val shown = mutableListOf<String?>()
        backgroundScope.launch {
            viewModel.thumbnail(notebookId, PageTheme.LIGHT).collect {
                shown += it?.decodeToString()
            }
        }
        runCurrent()

        // Inserted before, then deleted with the next one, then none is left.
        repository.allPages.value = pages
        runCurrent()
        repository.allPages.value = pages.take(2).map { it.copy(deletedAt = 1) } + pages[2]
        runCurrent()
        repository.allPages.value = emptyList()
        runCurrent()

        val expected = listOf(pages[1], pages[0], pages[2]).map { it.id.toString() } + null
        assertEquals(expected, shown)
    }

    @Test
    fun `the thumbnail of a notebook is in the theme asked for`() = runTest {
        val notebookId = UUID.randomUUID()
        val page = testPages(1, notebookId).single()
        repository.allPages.value = listOf(page)

        val picture = viewModel.thumbnail(notebookId, PageTheme.DARK).first()

        assertEquals("${page.id} dark", picture?.decodeToString())
    }

    @Test
    fun `a notebook whose pages cannot be read has no thumbnail`() = runTest {
        repository.failure = IOException("unreadable")

        assertNull(viewModel.thumbnail(UUID.randomUUID(), PageTheme.LIGHT).first())
    }

    private fun create(title: String) =
        viewModel.createNotebook(
            title,
            PageFormat.A4,
            PageOrientation.PORTRAIT,
            PageBackground.BLANK,
        )

    private fun idOf(title: String) = state.notebooks!!.single { it.title == title }.id
}
