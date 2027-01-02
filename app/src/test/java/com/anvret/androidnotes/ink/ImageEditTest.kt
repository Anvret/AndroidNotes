package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The images of a notebook in memory, in the files and in the undo history. */
class ImageEditTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeStrokeRepository(emptySet())
    private val pages = testPages(8)
    private val page = pages[0]
    private val session = sessionOn(storage)
    private val ink = session.ink
    private val place = newImagePlace(page.size, 400, 300)

    @Test
    fun `each action is one undo step, saved at once`() {
        val added = add()
        assertEquals(listOf(added), saved())
        val moved = ink.changeImage(page.id, added.movedBy(5_000.0, 0.0, page.size))!!
        val turned = ink.changeImage(page.id, moved.turnedBy(90.0, page.size))!!
        assertTrue(ink.deleteImage(page.id, turned))
        assertEquals(emptyList<PageImage>(), shown())

        undo()
        assertEquals(turned.look(), shown().single().look())
        undo()
        assertEquals(moved.look(), shown().single().look())
        undo()
        assertEquals(added.look(), shown().single().look())
        undo()
        assertEquals(emptyList<PageImage>(), shown())
        assertFalse(session.history.state.value.canUndo)

        repeat(3) { redo() }
        assertEquals(turned.look(), shown().single().look())
        assertEquals("the dates increase", storage.images.getValue(page.id), images())
    }

    @Test
    fun `an image changes no picture of the ink`() {
        val before = ink.pageInk(page.id)!!
        add()
        val after = ink.pageInk(page.id)!!
        assertEquals(before.version, after.version)
        assertSame(before.strokes, after.strokes)
        assertFalse(after.hasReplacedSince(before.version))
    }

    @Test
    fun `new images go above the others, deleted ones included`() {
        val first = add()
        val second = add()
        ink.deleteImage(page.id, second)
        val third = add()
        assertTrue(first.orderKey < second.orderKey && second.orderKey < third.orderKey)
    }

    @Test
    fun `an image goes on a page that is not loaded, above those it has`() {
        val far = pages[7]
        val first = runBlocking { ink.addImage(far, assetHash(0), place) }!!
        val second = runBlocking { ink.addImage(far, assetHash(1), place) }!!
        assertEquals(listOf(first, second), storage.images[far.id])
        undo()
        assertEquals(
            listOf(null, 1_001L),
            storage.images[far.id]!!.map { it.deletedAt }.map { it?.plus(1) },
        )
    }

    @Test
    fun `an image waits for the end of the read of its page`() {
        val gate = CompletableDeferred<Unit>()
        storage.loadGate = gate
        val slow = sessionOn(storage)
        val adding =
            CoroutineScope(Dispatchers.Unconfined).async {
                slow.ink.addImage(page, assetHash(0), place)
            }
        assertFalse(adding.isCompleted)
        gate.complete(Unit)
        val image = runBlocking { adding.await() }
        assertEquals(listOf(image), slow.ink.pageInk(page.id)!!.images)
    }

    @Test
    fun `a read-only page refuses every change`() {
        storage.images[page.id] = listOf(add())
        storage.readOnlyPages[page.id] = ReadOnlyReason.UNREADABLE
        val other = sessionOn(storage)
        val image = other.ink.pageInk(page.id)!!.images.single()
        assertNull(other.ink.changeImage(page.id, image.copy(centerX = 0)))
        assertFalse(other.ink.deleteImage(page.id, image))
        assertNull(runBlocking { other.ink.addImage(page, assetHash(0), place) })
        other.images.select(page, image.id)
        assertNull(other.images.selected)
    }

    @Test
    fun `an undo that cannot read the page changes nothing`() {
        val far = pages[7]
        runBlocking { ink.addImage(far, assetHash(0), place) }
        storage.failure = IOException("broken")
        assertThrows(IOException::class.java) { undo() }
        assertTrue(session.history.state.value.canUndo)
        assertNull(storage.images[far.id]!!.single().deletedAt)
    }

    @Test
    fun `an image that is gone cannot be changed`() {
        val image = add()
        undo()
        assertNull(ink.changeImage(page.id, image))
        assertNull(ink.changeImage(pages[7].id, image))
    }

    @Test
    fun `the images are there after the app was killed`() {
        val directory = folder.newFolder()
        val first = sessionOn(JournalStrokeRepository(directory, Dispatchers.Unconfined))
        val image = runBlocking { first.ink.addImage(page, assetHash(0), place) }!!
        val moved = first.ink.changeImage(page.id, image.movedBy(1_000.0, 0.0, page.size))!!

        // Nothing was closed.
        val second = sessionOn(JournalStrokeRepository(directory, Dispatchers.Unconfined))
        assertEquals(listOf(moved), second.ink.pageInk(page.id)!!.images)
    }

    @Test
    fun `strokes and images change together, in one save and one undo step`() {
        val image = add()
        ink.add(page.id, listOf(stroke(1)))
        val written = ink.pageInk(page.id)!!.strokes
        val saves = storage.savedEdits
        val moved = image.movedBy(5_000.0, 0.0, page.size)
        val copies = ink.changeTogether(page.id, written, listOf(moved)) { it.copy(color = 7) }!!
        assertEquals(1, storage.savedEdits - saves)
        assertEquals(7, copies.single().stroke.color)
        assertEquals(moved.centerX, shown().single().centerX)

        undo()
        assertEquals(image.look(), shown().single().look())
        assertEquals(written.single().stroke.id, liveStrokes().single().id)
        redo()
        assertEquals(moved.centerX, shown().single().centerX)
        assertEquals(7, liveStrokes().single().color)

        // Both deleted, then both back.
        val deleted = shown().map { it.copy(deletedAt = 1) }
        val strokes = ink.pageInk(page.id)!!.find(listOf(copies.single().stroke.id))!!
        assertEquals(emptyList<PageStroke>(), ink.changeTogether(page.id, strokes, deleted, null))
        assertEquals(0, shown().size + liveStrokes().size)
        undo()
        assertEquals(1 to 1, shown().size to liveStrokes().size)
    }

    @Test
    fun `nothing changes if one of the images is gone`() {
        val image = add()
        ink.add(page.id, listOf(stroke(1)))
        val written = ink.pageInk(page.id)!!.strokes
        ink.deleteImage(page.id, image)
        assertNull(ink.changeTogether(page.id, written, listOf(image)) { it.copy(color = 7) })
        assertNull(ink.changeTogether(page.id, emptyList(), emptyList(), null))
        assertEquals(written.single().stroke.id, liveStrokes().single().id)
    }

    // The selection

    @Test
    fun `the selection follows its image, and goes away with it`() {
        val image = add()
        val moved = ink.changeImage(page.id, image.movedBy(5_000.0, 0.0, page.size))!!
        session.images.select(page, image.id)
        assertEquals(moved, session.images.selected!!.image)
        undo()
        assertEquals(image.look(), session.images.selected!!.shown.look())
        undo()
        assertNull(session.images.selected)
        redo()
        assertNull("it does not come back", session.images.selected)
    }

    @Test
    fun `a change is saved once, at its end`() {
        val image = add()
        session.images.select(page, image.id)
        session.images.preview { it.movedBy(1_000.0, 0.0, page.size) }
        session.images.preview { it.movedBy(3_000.0, 0.0, page.size) }
        assertEquals(listOf(image), saved())
        assertEquals(image.centerX + 3_000, session.images.selected!!.shown.centerX)
        session.images.finishChange()
        assertEquals(image.centerX + 3_000, saved().single().centerX)
        assertFalse(session.images.selected!!.isChanging)
        undo()
        assertEquals(image.centerX, shown().single().centerX)
    }

    @Test
    fun `a change that ends where it started, or is given up, is no edit`() {
        val image = add()
        session.images.select(page, image.id)
        session.images.preview { it.movedBy(0.0, 0.0, page.size) }
        session.images.finishChange()
        session.images.preview { it.movedBy(9_000.0, 0.0, page.size) }
        session.images.cancelChange()
        assertSame(image, session.images.selected!!.shown)
        assertEquals(listOf(image), saved())
    }

    @Test
    fun `a crop is saved once, when it is confirmed, and can be made larger later`() {
        val image = add()
        val half = ImageCrop(0f, 0f, 0.5f, 1f)
        session.images.select(page, image.id)
        session.images.startCrop()
        assertTrue(session.images.isCropping.value)
        session.images.previewCrop(ImageCrop(0f, 0f, 0.7f, 1f))
        session.images.previewCrop(half)
        assertEquals("shown whole", ImageCrop.WHOLE, session.images.selected!!.shown.crop)
        assertEquals("not saved yet", listOf(image), saved())
        session.images.finishCrop()
        assertFalse(session.images.isCropping.value)
        assertEquals(image.copy(crop = half).look(), shown().single().look())
        assertEquals(half, session.images.selected!!.shown.crop)

        session.images.startCrop()
        assertEquals(half, session.images.crop)
        session.images.previewCrop(ImageCrop.WHOLE)
        session.images.finishCrop()
        assertEquals(image.look(), shown().single().look())

        undo()
        assertEquals(half, shown().single().crop)
        undo()
        assertEquals(image.look(), shown().single().look())
    }

    @Test
    fun `a crop that is cancelled, or the same as before, is no edit`() {
        val image = add()
        session.images.select(page, image.id)
        session.images.startCrop()
        session.images.finishCrop()
        session.images.startCrop()
        session.images.previewCrop(ImageCrop(0f, 0f, 0.5f, 1f))
        session.images.cancelCrop()
        assertSame(image, session.images.selected!!.shown)
        session.images.finishCrop()
        session.images.previewCrop(ImageCrop(0f, 0f, 0.5f, 1f))
        assertNull(session.images.crop)
        assertEquals(listOf(image), saved())
    }

    @Test
    fun `a crop is given up when its image changes, is dropped or leaves the screen`() {
        val image = add()
        val giveUp =
            listOf<() -> Unit>(
                { ink.changeImage(page.id, image.movedBy(5_000.0, 0.0, page.size)) },
                { session.land(isOnSelection = false, isSelectionVisible = false) },
                {
                    session.viewport.scrollToPage(7)
                    session.onViewportChanged()
                },
            )
        for (action in giveUp) {
            session.images.select(page, image.id)
            session.images.startCrop()
            session.images.previewCrop(ImageCrop(0f, 0f, 0.5f, 1f))
            action()
            assertFalse(session.images.isCropping.value)
            assertNull(session.images.crop)
            session.images.finishCrop()
            assertEquals(ImageCrop.WHOLE, saved().single().crop)
        }
    }

    @Test
    fun `an edit of something else does not end the crop`() {
        val image = add()
        session.images.select(page, image.id)
        session.images.startCrop()
        ink.add(page.id, listOf(stroke(1)))
        undo()
        assertTrue(session.images.isCropping.value)
    }

    // Locked images

    @Test
    fun `a lock keeps the place and the order, drops the selection and is one undo step`() {
        val image = add()
        val above = add()
        session.images.select(page, image.id)
        ink.changeImage(page.id, image.copy(isLocked = true))
        assertNull(session.images.selected)
        assertEquals(listOf(image.copy(isLocked = true).look(), above.look()), shownLooks())
        session.images.select(page, image.id)
        assertNull("nothing can select it", session.images.selected)
        undo()
        assertEquals(listOf(image.look(), above.look()), shownLooks())
        redo()
        assertTrue(shown().first().isLocked)
    }

    @Test
    fun `undo goes back through a lock and a crop of an image moved and deleted since`() {
        val image = add()
        val steps = mutableListOf(image)
        val changes =
            listOf<(PageImage) -> PageImage>(
                { it.croppedTo(ImageCrop(0f, 0f, 0.5f, 1f), page.size) },
                { it.copy(isLocked = true) },
                { it.copy(isLocked = false) },
                { it.movedBy(5_000.0, 0.0, page.size) },
            )
        for (change in changes) steps += ink.changeImage(page.id, change(steps.last()))!!
        ink.deleteImage(page.id, steps.last())
        for (step in steps.reversed()) {
            undo()
            assertEquals(step.look(), shown().single().look())
        }
        repeat(steps.size) { redo() }
        assertEquals(emptyList<PageImage>(), shown())
        undo()
        assertEquals(steps.last().look(), shown().single().look())
    }

    @Test
    fun `the locked images to choose from follow an undo`() {
        val locked = List(2) { lock(add()) }
        session.unlocking.start(page)
        assertEquals(locked, session.unlocking.images)
        ink.unlockImage(page.id, locked[0])
        assertEquals(1, session.unlocking.images.size)
        undo()
        assertEquals(2, session.unlocking.images.size)
        undo()
        assertEquals(listOf(locked[0].id), session.unlocking.images.map { it.id })
        // The second lock was undone; now its image, then the first lock.
        undo()
        undo()
        assertFalse(session.unlocking.isActive.value)
    }

    @Test
    fun `unlocking ends with the stylus, a selected image or its page`() {
        lock(add())
        val other = add()
        val ends =
            listOf<() -> Unit>(
                { session.land(isOnSelection = false, isSelectionVisible = false) },
                { session.images.select(page, other.id) },
                {
                    session.viewport.scrollToPage(7)
                    session.onViewportChanged()
                },
            )
        for (end in ends) {
            session.unlocking.start(page)
            assertTrue(session.unlocking.isActive.value)
            assertNull(session.images.selected)
            end()
            assertFalse(session.unlocking.isActive.value)
            assertTrue(session.unlocking.images.isEmpty())
        }
    }

    @Test
    fun `a read-only page has nothing to unlock`() {
        lock(add())
        storage.readOnlyPages[page.id] = ReadOnlyReason.UNREADABLE
        val other = sessionOn(storage)
        assertTrue(other.ink.lockedImages(page.id).isEmpty())
        other.unlocking.start(page)
        assertFalse(other.unlocking.isActive.value)
    }

    private fun lock(image: PageImage) = ink.changeImage(page.id, image.copy(isLocked = true))!!

    private fun shownLooks() = shown().map { it.look() }

    @Test
    fun `a page that is unloaded takes its selection away`() {
        val image = add()
        session.images.select(page, image.id)
        session.viewport.scrollToPage(7)
        session.onViewportChanged()
        assertNull(session.images.selected)
    }

    private fun add(): PageImage = runBlocking { ink.addImage(page, assetHash(0), place) }!!

    private fun saved() = storage.images[page.id].orEmpty()

    private fun images() = ink.pageInk(page.id)!!.images

    private fun liveStrokes() =
        ink.pageInk(page.id)!!.strokes.map { it.stroke }.filter { it.deletedAt == null }

    private fun shown() = images().filter { it.deletedAt == null }

    /** Without what every edit changes. */
    private fun PageImage.look() = copy(updatedAt = 0)

    private fun undo() = runBlocking { session.history.undo { ink.apply(it as InkEdit) } }

    private fun redo() = runBlocking { session.history.redo { ink.apply(it as InkEdit) } }

    private fun sessionOn(repository: StrokeRepository) =
        testSession(repository).also {
            it.viewport.resize(400, 300, 1.0)
            it.setPages(pages)
            assertNotNull(it)
        }
}
