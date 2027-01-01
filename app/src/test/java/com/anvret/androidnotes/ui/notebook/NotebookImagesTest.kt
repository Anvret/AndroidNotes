package com.anvret.androidnotes.ui.notebook

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.FakeAssetRepository
import com.anvret.androidnotes.data.FakeImageImporter
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.FakeThumbnailRepository
import com.anvret.androidnotes.data.FakeToolSettingsRepository
import com.anvret.androidnotes.data.FakeToolbarRepository
import com.anvret.androidnotes.data.ImageImportException
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageEdit
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.export.FakeNotebookExporter
import com.anvret.androidnotes.ink.SelectionHandle
import com.anvret.androidnotes.ink.TEST_DEVICE_ID
import com.anvret.androidnotes.ink.resizedBy
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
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

/** The images of an open notebook: import, menu, and leaving in the middle. */
class NotebookImagesTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val storage = FakeNotebookRepository()
    private val strokes = FakeStrokeRepository(storage.inkedPages)
    private val assets = FakeAssetRepository()

    /** While set, the row of an asset waits for it. */
    private var rowGate: CompletableDeferred<Unit>? = null
    private val importer = FakeImageImporter(assets)
    private val repository =
        object : NotebookRepository by storage {
            override suspend fun deleteEmptyLastPages(notebookId: UUID): List<PageEdit> {
                storage.inkedPages += strokes.images.keys
                return storage.deleteEmptyLastPages(notebookId)
            }
        }
    private val slowRows =
        object : AssetRepository by assets {
            override suspend fun addToPage(pageId: UUID, hash: AssetHash) {
                rowGate?.await()
                assets.addToPage(pageId, hash)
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
    private val page = pages[0]
    private val screen = ViewModelStore()
    private val viewModel by lazy { open() }

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `an image goes to the middle of its page and is selected, then is undone`() {
        assertEquals(page.id, viewModel.pageForImage())
        viewModel.importImage("uri", page.id)

        val image = saved().single()
        assertEquals("the row comes first", listOf(page.id to image.assetHash), assets.rows)
        assertEquals(105_000, image.centerX)
        assertEquals(148_500, image.centerY)
        assertEquals(40_000, image.width)
        assertEquals(30_000, image.height)
        assertEquals(image, viewModel.session.images.selected?.image)
        assertFalse(state.isImportingImage)

        viewModel.undo()
        assertEquals(emptyList<PageImage>(), shown())
        assertNull(viewModel.session.images.selected)
        viewModel.redo()
        assertEquals(1, shown().size)
    }

    @Test
    fun `one import at a time, in the page chosen before it`() {
        importer.gate = CompletableDeferred()
        viewModel.importImage("first", page.id)
        assertTrue(state.isImportingImage)
        assertNull(viewModel.pageForImage())
        viewModel.importImage("second", page.id)
        viewModel.session.showPage(pages[8].id)
        importer.gate?.complete(Unit)

        assertEquals(listOf("first"), importer.uris)
        assertEquals(1, saved().size)
        assertEquals("the page of the image comes back", 1, state.currentPage)
    }

    @Test
    fun `a cancelled import adds nothing, and another one can start`() {
        val gate = CompletableDeferred<Unit>().also { importer.gate = it }
        viewModel.importImage("uri", page.id)
        viewModel.cancelImageImport()
        gate.complete(Unit)
        assertFalse(state.isImportingImage)
        assertNull(state.pageError)
        assertTrue(assets.rows.isEmpty())

        viewModel.importImage("uri", page.id)
        assertEquals(1, saved().size)
    }

    @Test
    fun `a cancelled import that ends late does not touch the next one`() {
        val slowCodec = CompletableDeferred<Unit>().also { importer.codecGate = it }
        viewModel.importImage("first", page.id)
        viewModel.cancelImageImport()
        assertFalse(state.isImportingImage)
        importer.codecGate = null
        val gate = CompletableDeferred<Unit>().also { importer.gate = it }
        viewModel.importImage("second", page.id)
        assertTrue(state.isImportingImage)

        importer.failure = IOException("closed")
        slowCodec.complete(Unit)
        assertTrue("the second one still runs", state.isImportingImage)
        assertNull(state.pageError)
        importer.failure = null
        gate.complete(Unit)
        assertFalse(state.isImportingImage)
        assertEquals(1, saved().size)
    }

    @Test
    fun `each failure has its message`() {
        val messages =
            mapOf(
                ImageImportException(ImageImportException.Reason.UNSUPPORTED) to
                    PageError.IMAGE_UNSUPPORTED,
                ImageImportException(ImageImportException.Reason.DAMAGED) to
                    PageError.IMAGE_DAMAGED,
                ImageImportException(ImageImportException.Reason.TOO_LARGE) to
                    PageError.IMAGE_TOO_LARGE,
                ImageImportException(ImageImportException.Reason.UNREADABLE) to
                    PageError.IMAGE_UNREADABLE,
                IOException("full") to PageError.IMAGE_STORAGE,
            )
        for ((failure, message) in messages) {
            importer.failure = failure
            viewModel.importImage("uri", page.id)
            assertEquals(message, state.pageError)
            assertFalse(state.isImportingImage)
            viewModel.onPageErrorShown()
        }
        assertTrue(page.id !in strokes.images)
    }

    @Test
    fun `the page is deleted during the import`() {
        importer.gate = CompletableDeferred()
        viewModel.importImage("uri", page.id)
        viewModel.deletePage(page.id)
        importer.gate?.complete(Unit)
        assertEquals(PageError.MISSING, state.pageError)
        assertTrue(page.id !in strokes.images)
    }

    @Test
    fun `an empty last page removed while the picker was open is replaced`() {
        val lastPage = pages[8].id
        // Android closed the screen, then opened it again.
        val first = open()
        assertEquals(9, first.uiState.value.pageCount)
        screen.clear()
        assertEquals(1, livePages())
        viewModel.importImage("uri", lastPage)

        assertNull(state.pageError)
        assertEquals(2, livePages())
        val newPage = storage.allPages.value.last { it.deletedAt == null }
        assertEquals(1, strokes.images.getValue(newPage.id).size)
        assertEquals(2, state.currentPage)
        viewModel.undo()
        viewModel.undo()
        assertEquals("the image, then its page", 1, livePages())
    }

    @Test
    fun `a failed import makes no page`() {
        importer.failure = ImageImportException(ImageImportException.Reason.DAMAGED)
        viewModel.importImage("uri", UUID.randomUUID())
        assertEquals(PageError.IMAGE_DAMAGED, state.pageError)
        assertEquals(9, livePages())
    }

    @Test
    fun `a read-only page gets no image`() {
        strokes.readOnlyPages[page.id] = ReadOnlyReason.UNREADABLE
        assertNull(viewModel.pageForImage())
        assertEquals(PageError.NOT_WRITABLE, state.pageError)
        viewModel.onPageErrorShown()
        // Chosen before the page was read.
        viewModel.importImage("uri", page.id)
        assertEquals(PageError.NOT_WRITABLE, state.pageError)
        assertTrue(page.id !in strokes.images)
    }

    @Test
    fun `leaving the notebook gives up an image that is still being read`() {
        val gate = CompletableDeferred<Unit>().also { importer.gate = it }
        viewModel.importImage("uri", pages[8].id)
        screen.clear()
        gate.complete(Unit)
        assertTrue(assets.rows.isEmpty())
        assertTrue(strokes.images.isEmpty())
        assertEquals("the empty pages went away", 1, livePages())
    }

    @Test
    fun `leaving the notebook waits for an image that has started to be placed`() {
        val gate = CompletableDeferred<Unit>().also { rowGate = it }
        viewModel.importImage("uri", pages[8].id)
        screen.clear()
        assertEquals("not cleaned up yet", 9, livePages())
        gate.complete(Unit)
        assertEquals(1, strokes.images.getValue(pages[8].id).size)
        assertEquals(9, livePages())
    }

    @Test
    fun `the menu moves an image by one and deletes it, each as one undo step`() {
        repeat(3) { viewModel.importImage("uri", page.id) }
        val (bottom, middle, top) = saved().map { it.id }
        openMenu(top)
        assertFalse(checkNotNull(state.imageMenu).canBringForward)
        assertTrue(checkNotNull(state.imageMenu).canSendBackward)
        assertEquals(top, viewModel.session.images.selected?.image?.id)
        viewModel.sendImageBackward()
        assertNull(state.imageMenu)
        assertEquals(listOf(bottom, top, middle), shownIds())

        openMenu(bottom)
        viewModel.bringImageForward()
        assertEquals(listOf(top, bottom, middle), shownIds())
        openMenu(bottom)
        viewModel.deleteImage()
        assertEquals(listOf(top, middle), shownIds())
        assertNull(viewModel.session.images.selected)

        viewModel.undo()
        assertEquals(listOf(top, bottom, middle), shownIds())
        viewModel.undo()
        viewModel.undo()
        assertEquals(listOf(bottom, middle, top), shownIds())
    }

    @Test
    fun `the menu starts a crop, which is confirmed or cancelled`() {
        viewModel.importImage("uri", page.id)
        val id = saved().single().id
        val half = ImageCrop(0f, 0f, 0.5f, 1f)
        openMenu(id)
        // Dropped meanwhile.
        viewModel.session.images.clear()
        viewModel.cropImage()
        assertNull(state.imageMenu)
        assertEquals(ImageMode.CROP, state.imageMode)
        viewModel.session.images.previewCrop(half)
        viewModel.closeImageMode()
        assertNull(state.imageMode)
        assertEquals(ImageCrop.WHOLE, saved().single().crop)

        openMenu(id)
        viewModel.cropImage()
        viewModel.session.images.previewCrop(half)
        viewModel.confirmImageCrop()
        viewModel.confirmImageCrop()
        assertNull(state.imageMode)
        assertEquals(half, saved().single().crop)
        viewModel.undo()
        assertEquals(ImageCrop.WHOLE, saved().single().crop)
        assertEquals(1, shown().size)
    }

    @Test
    fun `the whole image comes back in one step, even far larger than its page`() {
        viewModel.importImage("uri", page.id)
        val images = viewModel.session.images
        images.startCrop()
        images.previewCrop(ImageCrop(0.4f, 0.4f, 0.5f, 0.5f))
        viewModel.confirmImageCrop()
        images.preview {
            it.resizedBy(SelectionHandle.BOTTOM_RIGHT, 100_000.0, 100_000.0, page.size)
        }
        images.finishChange()
        val enlarged = saved().single()
        assertTrue(enlarged.width > 1_000_000)

        openMenu(enlarged.id)
        viewModel.cropImage()
        viewModel.cropToWholeImage()
        assertEquals("not confirmed yet", enlarged, saved().single())
        viewModel.confirmImageCrop()
        assertEquals(ImageCrop.WHOLE, saved().single().crop)
        viewModel.undo()
        assertEquals(enlarged.copy(updatedAt = 0), saved().single().copy(updatedAt = 0))
        viewModel.cropToWholeImage()
        assertEquals("nothing without a crop", enlarged.crop, saved().single().crop)
    }

    @Test
    fun `an import that ends during a crop or an unlocking lets it go on`() {
        repeat(2) { viewModel.importImage("uri", page.id) }
        val first = saved()[0]
        val half = ImageCrop(0f, 0f, 0.5f, 1f)
        val gate = CompletableDeferred<Unit>().also { importer.gate = it }
        viewModel.importImage("uri", pages[8].id)
        openMenu(first.id)
        viewModel.cropImage()
        viewModel.session.images.previewCrop(half)
        gate.complete(Unit)
        assertEquals("it is placed", 1, strokes.images.getValue(pages[8].id).size)
        assertEquals("no scroll", 1, state.currentPage)
        assertEquals(half, viewModel.session.images.crop)
        viewModel.confirmImageCrop()
        assertEquals(half, saved().first { it.id == first.id }.crop)

        for (id in saved().map { it.id }) {
            openMenu(id)
            viewModel.lockImage()
        }
        val secondGate = CompletableDeferred<Unit>().also { importer.gate = it }
        viewModel.importImage("uri", page.id)
        viewModel.openPageMenu(page, 10f, 20f)
        viewModel.unlockImages()
        secondGate.complete(Unit)
        assertEquals(3, shown().size)
        assertEquals(ImageMode.UNLOCK, state.imageMode)
    }

    @Test
    fun `leaving the notebook during a crop saves nothing`() {
        viewModel.importImage("uri", page.id)
        openMenu(saved().single().id)
        viewModel.cropImage()
        viewModel.session.images.previewCrop(ImageCrop(0f, 0f, 0.5f, 1f))
        screen.clear()
        assertEquals(ImageCrop.WHOLE, saved().single().crop)
    }

    @Test
    fun `the only locked image is unlocked from the page menu, and selected`() {
        viewModel.importImage("uri", page.id)
        viewModel.openPageMenu(page, 10f, 20f)
        assertFalse(checkNotNull(state.pageMenu).hasLockedImages)
        openMenu(saved().single().id)
        viewModel.lockImage()
        assertTrue(saved().single().isLocked)
        assertNull(viewModel.session.images.selected)

        viewModel.openPageMenu(page, 10f, 20f)
        assertTrue(checkNotNull(state.pageMenu).hasLockedImages)
        viewModel.unlockImages()
        assertNull(state.pageMenu)
        assertNull(state.imageMode)
        assertFalse(saved().single().isLocked)
        assertEquals(saved().single(), viewModel.session.images.selected?.image)
        viewModel.undo()
        assertTrue(saved().single().isLocked)
        viewModel.undo()
        assertFalse(saved().single().isLocked)
        assertEquals("the image itself is another step", 1, shown().size)
    }

    @Test
    fun `several locked images are shown to choose from, until the user ends it`() {
        repeat(3) { viewModel.importImage("uri", page.id) }
        for (id in saved().map { it.id }) {
            openMenu(id)
            viewModel.lockImage()
        }
        viewModel.openPageMenu(page, 10f, 20f)
        viewModel.unlockImages()
        assertEquals(ImageMode.UNLOCK, state.imageMode)
        assertTrue(saved().all { it.isLocked })
        viewModel.session.unlocking.tap(105f, 148f, 0f)
        assertEquals(listOf(true, true, false), saved().map { it.isLocked })
        assertEquals("two are left", ImageMode.UNLOCK, state.imageMode)
        viewModel.undo()
        assertTrue(saved().all { it.isLocked })
        viewModel.closeImageMode()
        assertNull(state.imageMode)
    }

    @Test
    fun `a page with a deleted locked image has nothing to unlock`() {
        viewModel.importImage("uri", page.id)
        openMenu(saved().single().id)
        viewModel.lockImage()
        viewModel.session.ink.deleteImage(page.id, saved().single())
        viewModel.openPageMenu(page, 10f, 20f)
        assertFalse(checkNotNull(state.pageMenu).hasLockedImages)
        viewModel.unlockImages()
        assertNull(state.imageMode)
    }

    @Test
    fun `the menu of an image that is gone does nothing`() {
        viewModel.importImage("uri", page.id)
        val image = saved().single()
        openMenu(image.id)
        viewModel.session.ink.deleteImage(page.id, image)
        viewModel.deleteImage()
        viewModel.bringImageForward()
        assertNull(state.imageMenu)
        openMenu(image.id)
        viewModel.undo()
        assertNull("it may not be true any more", state.imageMenu)
        assertEquals(1, shown().size)
    }

    @Test
    fun `the menu of an image closes when a merge changes the images of its page`() {
        repeat(2) { viewModel.importImage("uri", page.id) }
        val (bottom, top) = saved()
        openMenu(bottom.id)
        val other = checkNotNull(viewModel.session.ink.pageInk(pages[1].id))
        runBlocking {
            viewModel.session.ink.showMerged(
                pages[1].id,
                PageStrokes(emptyList(), images = other.images),
            )
        }
        assertTrue("nothing new there", state.imageMenu != null)

        val deleted = top.copy(updatedAt = top.updatedAt + 1_000, deletedAt = top.updatedAt + 1_000)
        runBlocking {
            viewModel.session.ink.showMerged(
                page.id,
                PageStrokes(emptyList(), images = listOf(deleted)),
            )
        }

        assertNull("bring forward is no longer possible", state.imageMenu)
    }

    @Test
    fun `an image is pasted once the page is known to use its file`() {
        val target = pages[1]
        viewModel.importImage("uri", page.id)
        val image = saved().single()
        copyWithLasso(image)
        assertTrue(state.hasSelection)
        assertFalse("nothing to recolor", state.canRecolorSelection)

        val gate = CompletableDeferred<Unit>().also { rowGate = it }
        viewModel.openPageMenu(target, xPx = 1_200f, yPx = 900f)
        viewModel.paste()
        assertNull("the row comes first", strokes.images[target.id])
        // Whatever is copied meanwhile, it is the first copy that is pasted.
        viewModel.session.selection.clear()
        gate.complete(Unit)
        val pasted = strokes.images.getValue(target.id).single()
        assertEquals(image.assetHash, pasted.assetHash)
        assertFalse(image.id == pasted.id)
        assertEquals(target.id to image.assetHash, assets.rows.last())
        assertEquals(pasted, viewModel.session.selection.selected?.images?.single())
        viewModel.undo()
        assertEquals(1, strokes.images.getValue(target.id).count { it.deletedAt != null })
    }

    @Test
    fun `nothing is pasted, not even the strokes, once one of the files is purged`() {
        repeat(2) { viewModel.importImage("uri", page.id) }
        val session = viewModel.session
        session.ink.add(page.id, listOf(stroke(1)))
        val ink = checkNotNull(session.ink.pageInk(page.id))
        session.selection.select(page, ink.strokes, ink.images)
        assertTrue(state.canRecolorSelection)
        viewModel.copySelection()
        assets.stored -= ink.images.last().assetHash

        val saves = strokes.savedEdits
        viewModel.openPageMenu(pages[1], xPx = 1_200f, yPx = 900f)
        viewModel.paste()
        assertEquals(PageError.STORAGE, state.pageError)
        assertEquals(saves, strokes.savedEdits)
        assertNull(strokes.images[pages[1].id])
    }

    @Test
    fun `leaving the notebook during a paste adds nothing`() {
        viewModel.importImage("uri", page.id)
        copyWithLasso(saved().single())
        val gate = CompletableDeferred<Unit>().also { rowGate = it }
        viewModel.openPageMenu(pages[1], xPx = 1_200f, yPx = 900f)
        viewModel.paste()
        val saves = strokes.savedEdits
        screen.clear()
        gate.complete(Unit)
        assertEquals(saves, strokes.savedEdits)
    }

    private fun copyWithLasso(image: PageImage) {
        viewModel.session.selection.select(page, emptyList(), listOf(image))
        viewModel.copySelection()
    }

    private fun openMenu(id: UUID) {
        val image = saved().single { it.id == id }
        viewModel.openImageMenu(page, image, xPx = 10f, yPx = 20f)
    }

    private fun saved() = strokes.images[page.id].orEmpty()

    private fun shown() = saved().filter { it.deletedAt == null }

    private fun shownIds() = shown().map { it.id }

    private fun livePages() = storage.allPages.value.count { it.deletedAt == null }

    private fun open(): NotebookViewModel {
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
                    slowRows,
                    importer,
                    OpenNotebooks(repository, CoroutineScope(Dispatchers.Unconfined)),
                    FakeNotebookExporter(),
                    deviceId = { TEST_DEVICE_ID },
                    computing = Dispatchers.Unconfined,
                )
            }
        }
        return ViewModelProvider(screen, factory)[NotebookViewModel::class.java].apply {
            session.viewport.resize(2400, 1600, 10.0)
        }
    }
}
