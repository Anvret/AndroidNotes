package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

/** Strokes from the pen up to the hand-over by the wet layer, in every order. */
class NotebookInkTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeStrokeRepository(emptySet())
    private val pages = testPages(6)
    private val page = pages[0]
    private val history = EditHistory()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val ink = inkOn(storage).apply { keepLoaded(pages.take(3)) }

    /** The IDs of the wet layer are numbers here. */
    private val waiting = WaitingStrokes<Int>(ink)

    @Test
    fun `a stroke is saved and undoable at pen up, and shown once handed over`() {
        val stroke = write()
        waiting.add(1, stroke.id)

        assertEquals(listOf(stroke), saved())
        assertTrue(history.state.value.canUndo)
        assertEquals(emptyList<UUID>(), shown())

        waiting.handOver(setOf(1))
        assertEquals(listOf(stroke.id), shown())
        assertTrue(waiting.isEmpty)
        assertEquals("saved once", 1, saved().size)
    }

    @Test
    fun `an undo right after pen up undoes that stroke, which never becomes dry`() {
        val first = write()
        waiting.add(1, first.id)
        waiting.handOver(setOf(1))
        val second = write()
        waiting.add(2, second.id)

        undo()
        waiting.handOver(setOf(2))

        assertEquals(listOf(first.id), shown())
        assertEquals(listOf(null, 1_000L), saved().map { it.deletedAt })

        runBlocking { history.redo { ink.apply(it as InkEdit) } }
        assertEquals(listOf(first.id, second.id), shown())
    }

    @Test
    fun `a stroke undone and redone before its hand-over shows after it`() {
        val stroke = write()
        waiting.add(1, stroke.id)
        undo()
        runBlocking { history.redo { ink.apply(it as InkEdit) } }
        assertEquals("still drawn by the wet layer", emptyList<UUID>(), shown())
        waiting.handOver(setOf(1))
        assertEquals(listOf(stroke.id), shown())
    }

    @Test
    fun `an undo asked during a page action waits for the stroke finished meanwhile`() {
        val gate = CompletableDeferred<Unit>()
        scope.launchPerform { gate.await().let { null } }
        val stroke = write()
        scope.launchUndo()
        assertNull(saved().single().deletedAt)

        gate.complete(Unit)

        assertEquals(stroke.id, saved().single { it.deletedAt != null }.id)
    }

    @Test
    fun `several strokes wait together, on several pages`() {
        val a = write()
        val b = write()
        val c = write(pages[1])
        waiting.add(1, a.id)
        waiting.add(2, b.id)
        waiting.add(3, c.id)
        assertTrue(a.orderKey < b.orderKey)

        waiting.handOver(setOf(3, 2, 99))
        assertEquals(listOf(b.id), shown())
        assertEquals(listOf(c.id), shown(pages[1]))
        assertFalse(waiting.isEmpty)

        waiting.handOverAll()
        assertEquals(listOf(a.id, b.id), shown())
        // The wet layer hands them over all the same, later.
        waiting.handOver(setOf(1))
        assertEquals(listOf(a.id, b.id), shown())
    }

    @Test
    fun `a page unloaded before the hand-over has the stroke when it comes back`() {
        val stroke = write()
        waiting.add(1, stroke.id)
        ink.keepLoaded(pages.drop(3))
        waiting.handOver(setOf(1))

        ink.keepLoaded(pages.take(3))
        assertEquals(listOf(stroke.id), shown())
    }

    @Test
    fun `a stroke finished after its page was unloaded is saved above the others`() {
        val first = write()
        val target = checkNotNull(ink.target(page))
        ink.keepLoaded(pages.drop(3))

        val second = write(target = target)

        assertEquals(listOf(first.id, second.id), saved().map { it.id })
        assertTrue(second.orderKey > first.orderKey)
    }

    @Test
    fun `an edit made while the page is being read is not lost`() {
        val first = write()
        val target = checkNotNull(ink.target(page))
        ink.keepLoaded(emptyList())
        // The strokes are read, but not delivered yet.
        val gate = CompletableDeferred<Unit>().also { storage.loadGate = it }
        ink.keepLoaded(pages.take(1))
        assertNull(ink.pageInk(page.id))

        val second = write(target = target)
        gate.complete(Unit)

        assertEquals(
            listOf(first.id, second.id),
            ink.pageInk(page.id)?.strokes?.map { it.stroke.id },
        )
    }

    @Test
    fun `a stroke on a page being read is saved above its strokes once it is read`() {
        storage.strokes[pages[3].id] = listOf(strokeAt(5, 10))
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val first = write(pages[3])
        val second = write(pages[3])
        waiting.add(1, first.id)
        waiting.add(2, second.id)
        assertEquals("maybe read-only", 1, saved(pages[3]).size)

        waiting.handOver(setOf(1))
        assertEquals(listOf(first.id), ink.dryDrafts(pages[3].id).map { it.stroke.id })
        gate.complete(Unit)

        val strokes = saved(pages[3])
        assertEquals(listOf(first.id, second.id), strokes.drop(1).map { it.id })
        assertEquals(strokes.sortedBy { it.orderKey }, strokes)
        assertEquals(3, strokes.map { it.orderKey }.toSet().size)
        assertTrue(strokes.drop(1).all { it.deviceId == TEST_DEVICE_ID })
        assertTrue(ink.dryDrafts(pages[3].id).isEmpty())
        assertEquals("the second is still wet", 2, shown(pages[3]).size)
        waiting.handOverAll()
        assertEquals(3, shown(pages[3]).size)
    }

    @Test
    fun `an undo of a stroke on a page being read waits for it to be saved`() {
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val stroke = write(pages[3])
        scope.launchUndo()
        gate.complete(Unit)

        assertEquals(stroke.id, saved(pages[3]).single { it.deletedAt != null }.id)
        assertTrue(history.state.value.canRedo)
    }

    @Test
    fun `an undo between two drafts can unload their page`() {
        val main = MainLikeDispatcher()
        val scope = CoroutineScope(main)
        val ink = inkOn(storage, scope)
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        main.runAll()
        val target = checkNotNull(ink.target(pages[3]))
        val drafts =
            List(3) {
                val draft = ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS)
                // All but the last one are undone.
                if (it < 2) {
                    scope.launch {
                        history.undo { edit ->
                            ink.apply(edit as InkEdit)
                            // The undo shows another page.
                            ink.keepLoaded(pages.take(1))
                        }
                    }
                }
                draft?.stroke?.id
            }
        main.runAll()
        gate.complete(Unit)
        main.runAll()

        val saved = saved(pages[3])
        assertEquals(drafts, saved.map { it.id })
        assertEquals(listOf(false, false, true), saved.map { it.deletedAt == null })
        assertNull(ink.pageInk(pages[3].id))
        assertNotNull(ink.pageInk(page.id))
    }

    @Test
    fun `the outline of a draft is not computed again once it is saved`() {
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val target = checkNotNull(ink.target(pages[3]))
        val draft = ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS)
        gate.complete(Unit)
        assertSame(draft?.shape, ink.pageInk(pages[3].id)?.strokes?.single()?.shape)
    }

    @Test
    fun `leaving the notebook tries to read a page twice before giving up`() = runBlocking {
        val failing = FailingOnce(storage)
        val ink = inkOn(failing)
        holdLoads()
        ink.keepLoaded(listOf(page))
        val target = checkNotNull(ink.target(page))
        val stroke =
            checkNotNull(ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS))
        ink.close()
        storage.loadGate = null
        failing.mustFail = true

        ink.saveLastDrafts()

        assertEquals(listOf(stroke.stroke.id), saved().map { it.id })
    }

    @Test
    fun `a stroke on a page that turns out to be read-only is refused, never saved`() {
        storage.readOnlyPages[pages[3].id] = ReadOnlyReason.UNREADABLE
        var refused = 0
        ink.onStrokeRefused = { refused++ }
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val target = checkNotNull(ink.target(pages[3]))
        write(pages[3])
        gate.complete(Unit)

        assertEquals(1, refused)
        assertFalse(history.state.value.canUndo)
        // The page is known to be read-only when this pen is lifted.
        assertNull(ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS))
        assertTrue(saved(pages[3]).isEmpty())
    }

    @Test
    fun `a page left while it is being read keeps its stroke, then is unloaded`() {
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val target = checkNotNull(ink.target(pages[4]))
        val before = write(pages[3])
        ink.keepLoaded(pages.take(1))
        val after = write(target = target)
        gate.complete(Unit)

        assertEquals(listOf(before), saved(pages[3]).map { it.copy(orderKey = before.orderKey) })
        assertEquals(listOf(after.id), saved(pages[4]).map { it.id })
        assertNull(ink.pageInk(pages[3].id))
        assertNull(ink.pageInk(pages[4].id))
        assertNotNull(ink.pageInk(page.id))
    }

    @Test
    fun `leaving the notebook while a page is being read keeps its strokes`() = runBlocking {
        val gate = holdLoads()
        ink.keepLoaded(pages.drop(3))
        val strokes = listOf(write(pages[3]), write(pages[3]))
        scope.cancel()
        ink.close()
        storage.loadGate = null
        gate.complete(Unit)
        assertTrue(saved(pages[3]).isEmpty())

        ink.saveLastDrafts()

        val saved = saved(pages[3])
        assertEquals(strokes.map { it.id }, saved.map { it.id })
        assertTrue(saved[0].orderKey < saved[1].orderKey)
    }

    @Test
    fun `leaving the notebook never saves on a page that cannot be read`() = runBlocking {
        holdLoads()
        ink.keepLoaded(pages.drop(3))
        write(pages[3])
        scope.cancel()
        ink.close()
        storage.loadGate = null
        storage.readOnlyPages[pages[3].id] = ReadOnlyReason.UNREADABLE
        ink.saveLastDrafts()
        assertTrue(saved(pages[3]).isEmpty())
    }

    @Test
    fun `a page unloaded before it was read is not compacted`() {
        holdLoads()
        ink.keepLoaded(pages.drop(3))
        storage.compactedPages.clear()
        ink.keepLoaded(emptyList())
        assertTrue(storage.compactedPages.isEmpty())
    }

    @Test
    fun `nothing is ever saved on a read-only page`() {
        storage.strokes[pages[3].id] = listOf(strokeAt(1, 10))
        storage.readOnlyPages[pages[3].id] = ReadOnlyReason.NEWER_VERSION
        ink.keepLoaded(pages.drop(3))

        assertNull(ink.target(pages[3]))
        assertEquals("what is readable is shown", 1, shown(pages[3]).size)
        assertEquals(
            mapOf(pages[3].id to ReadOnlyReason.NEWER_VERSION),
            ink.readOnlyPages.value,
        )
        val edit = InkEdit(pages[3], deleted = listOf(strokeAt(1, 10).id))
        assertThrows(IOException::class.java) { runBlocking { ink.apply(edit) } }

        ink.keepLoaded(pages.take(3))
        assertTrue(ink.readOnlyPages.value.isEmpty())
        assertThrows("not loaded", IOException::class.java) { runBlocking { ink.apply(edit) } }
    }

    @Test
    fun `a page that cannot be read is read-only until it is loaded again`() {
        storage.failure = IOException("broken")
        ink.keepLoaded(pages.drop(3))
        assertNull(ink.target(pages[3]))
        assertEquals(ReadOnlyReason.UNREADABLE, ink.readOnlyPages.value[pages[3].id])

        storage.failure = null
        ink.keepLoaded(emptyList())
        ink.keepLoaded(pages.drop(3))
        assertNotNull(ink.target(pages[3]))
    }

    @Test
    fun `without a device ID nothing can be written`() {
        val ink = inkOn(storage, deviceId = { throw IOException("full") })
        ink.keepLoaded(pages)
        assertNull(ink.target(page))
    }

    @Test
    fun `only the pages asked for are loaded, once, and compacted when they leave`() {
        ink.keepLoaded(pages.subList(1, 5))
        assertEquals(pages.take(5).map { it.id }, storage.loadedPages)
        assertEquals(listOf(page.id), storage.compactedPages)

        ink.compact()
        assertEquals(pages.take(5).map { it.id }.toSet(), storage.compactedPages.toSet())
        storage.compactedPages.clear()
        ink.close()
        assertEquals(4, storage.compactedPages.size)
    }

    @Test
    fun `a page is never unloaded because its own data changed`() {
        ink.keepLoaded(pages.take(3).map { it.copy(updatedAt = 9) })
        assertEquals(3, storage.loadedPages.size)
    }

    @Test
    fun `leaving the notebook right after pen up keeps the stroke and its page`() = runBlocking {
        val files = JournalStrokeRepository(folder.root)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val ink = inkOn(files, scope)
        ink.keepLoaded(listOf(page))
        while (ink.pageInk(page.id) == null) delay(1)

        val target = checkNotNull(ink.target(page))
        val stroke =
            checkNotNull(ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS))
                .stroke
        scope.cancel()
        ink.close()

        assertTrue("not an empty page", files.hasInk(page))
        assertEquals(listOf(stroke), files.load(page).strokes)
        // After a restart, the points are those that were seen.
        val reopened = JournalStrokeRepository(folder.root).load(page).strokes.single()
        assertEquals(POINTS, reopened.points)
        assertEquals(stroke, reopened)
    }

    // Merge of another copy.

    @Test
    fun `a merge shows on an open page, apart from the undo history`() = runBlocking {
        val mine = write()
        waiting.add(1, mine.id)
        waiting.handOver(setOf(1))
        val before = checkNotNull(ink.pageInk(page.id))
        var changes = 0
        ink.onInkChanged = { changes++ }
        val other = elsewhere(UUID(0, 1))

        ink.showMerged(page.id, PageStrokes(listOf(other, mine)))

        val after = checkNotNull(ink.pageInk(page.id))
        assertEquals(setOf(mine.id, other.id), shown().toSet())
        assertEquals(1, changes)
        assertSame("its pictures are completed, not drawn again", before.origin, after.origin)
        assertEquals(
            listOf(other.id),
            after.changesSince(before.version, MmBox(-1e6f, -1e6f, 1e6f, 1e6f))?.added?.map {
                it.stroke.id
            },
        )
        // The only edit to undo is the one of the user.
        storage.strokes[page.id] = listOf(other, mine)
        undo()
        assertEquals(listOf(other.id), shown())
        assertFalse(history.state.value.canUndo)

        ink.showMerged(page.id, PageStrokes(listOf(other)))
        assertEquals("nothing new", 2, changes)
    }

    @Test
    fun `undo and redo still work on a stroke that a merge erased`() = runBlocking {
        val stroke = write()
        waiting.add(1, stroke.id)
        waiting.handOver(setOf(1))
        // Erased elsewhere, by a clock that is ahead.
        val erased = stroke.withDeletedAt(9_000, now = 9_000)
        storage.strokes[page.id] = listOf(erased)
        ink.showMerged(page.id, PageStrokes(listOf(erased)))
        assertEquals(emptyList<UUID>(), shown())

        undo()
        assertEquals(emptyList<UUID>(), shown())
        history.redo { ink.apply(it as InkEdit) }

        assertEquals(listOf(stroke.id), shown())
        assertEquals(listOf(null), saved().map { it.deletedAt })
        assertTrue(saved().single().updatedAt > erased.updatedAt)
    }

    @Test
    fun `a merge waits for the end of the touch, and keeps the stroke then written`() {
        val other = elsewhere(UUID(0, 1))
        ink.touches.start()
        val settled = scope.launch { ink.awaitSettled(page.id) }
        val showing = scope.launch { ink.showMerged(page.id, PageStrokes(listOf(other))) }
        assertFalse(settled.isCompleted)
        assertEquals(emptyList<UUID>(), shown())

        val mine = write()
        waiting.add(1, mine.id)
        assertFalse(showing.isCompleted)
        ink.touches.end()

        assertTrue(settled.isCompleted)
        assertTrue(showing.isCompleted)
        assertEquals(listOf(other.id), shown())
        assertTrue("still wet", ink.pageInk(page.id)!!.strokes.single { it.isWet }.stroke == mine)
        waiting.handOver(setOf(1))
        assertEquals(setOf(other.id, mine.id), shown().toSet())
    }

    @Test
    fun `a merge during the read of a page waits for its drafts, and is not lost`() {
        ink.keepLoaded(emptyList())
        val gate = holdLoads()
        ink.keepLoaded(pages.take(1))
        val draft = write()
        waiting.add(1, draft.id)
        val settled = scope.launch { ink.awaitSettled(page.id) }
        val other = elsewhere(UUID(0, 1))
        // The merge of an earlier attempt: what is being read does not have it.
        scope.launch { ink.showMerged(page.id, PageStrokes(listOf(other))) }
        assertFalse(settled.isCompleted)

        gate.complete(Unit)

        assertTrue(settled.isCompleted)
        assertEquals(listOf(draft.id), saved().map { it.id })
        waiting.handOver(setOf(1))
        assertEquals(setOf(other.id, draft.id), shown().toSet())
    }

    @Test
    fun `what merges gave during a read is computed off the main thread, without losing any`() {
        val worker = MainLikeDispatcher()
        val gate = holdLoads()
        val ink = inkOn(storage, computing = worker).apply { keepLoaded(pages.take(1)) }
        val others = (1L..2L).map { elsewhere(UUID(0, it)) }
        scope.launch { ink.showMerged(page.id, PageStrokes(others.take(1))) }
        gate.complete(Unit)
        worker.runNext()
        assertNull("the first merge is still to compute", ink.pageInk(page.id))
        scope.launch { ink.showMerged(page.id, PageStrokes(others.drop(1))) }

        worker.runNext()
        assertNull("the second one too", ink.pageInk(page.id))
        worker.runNext()

        assertEquals(others, ink.pageInk(page.id)?.strokes?.map { it.stroke })
    }

    @Test
    fun `nobody waits for a touch once the notebook is closed`() {
        ink.touches.start()
        val showing = scope.launch {
            ink.showMerged(page.id, PageStrokes(listOf(elsewhere(UUID(0, 1)))))
        }
        ink.close()
        assertTrue(showing.isCompleted)
    }

    @Test
    fun `other ink with the same ID replaces the pictures of the page`() = runBlocking {
        val stroke = write()
        waiting.add(1, stroke.id)
        waiting.handOver(setOf(1))
        val before = checkNotNull(ink.pageInk(page.id))
        val longer = StrokePoints(IntArray(9) { it }, IntArray(9), IntArray(9) { it })

        ink.showMerged(page.id, PageStrokes(listOf(stroke.copy(points = longer))))

        val after = checkNotNull(ink.pageInk(page.id))
        assertEquals(longer, after.strokes.single().shape.stroke.points)
        assertFalse(before.origin === after.origin)
    }

    @Test
    fun `a merge shows the images of the other copy on an open page`() = runBlocking {
        val mine = image(0)
        storage.images[page.id] = listOf(mine)
        ink.keepLoaded(emptyList())
        ink.keepLoaded(pages.take(1))
        var changes = 0
        ink.onInkChanged = { changes++ }
        val moved = mine.copy(updatedAt = 9_000, centerX = 1)
        val added = image(1)

        ink.showMerged(page.id, PageStrokes(emptyList(), images = listOf(moved, added)))

        assertEquals(listOf(moved, added), ink.pageInk(page.id)?.images)
        assertEquals(1, changes)
        val deleted = added.copy(updatedAt = 9_500, deletedAt = 9_500)
        ink.showMerged(page.id, PageStrokes(emptyList(), images = listOf(deleted)))
        assertEquals(listOf(moved, deleted), ink.pageInk(page.id)?.images)
        assertEquals(2, changes)
        assertFalse("not in the history", history.state.value.canUndo)
    }

    @Test
    fun `images that merges gave during a read are not lost`() {
        ink.keepLoaded(emptyList())
        val gate = holdLoads()
        ink.keepLoaded(pages.take(1))
        val theirs = image(1)
        scope.launch { ink.showMerged(page.id, PageStrokes(emptyList(), images = listOf(theirs))) }

        gate.complete(Unit)

        assertEquals(listOf(theirs), ink.pageInk(page.id)?.images)
    }

    /** A stroke written on another device. */
    private fun elsewhere(id: UUID) =
        Stroke(
            id = id,
            deviceId = UUID(0, 7),
            createdAt = 500,
            updatedAt = 500,
            deletedAt = null,
            orderKey = FractionalIndex("a0"),
            tool = StrokeTool.PEN,
            brushVersion = 1,
            color = INK_COLOR,
            width = 500,
            points = POINTS,
        )

    /**
     * Like `Dispatchers.Main.immediate`: what resumes during a task runs at once, inside it. The
     * unconfined dispatcher would wait for the end of the task.
     */
    private class MainLikeDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        private var isRunning = false

        override fun isDispatchNeeded(context: CoroutineContext) = !isRunning

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks += block
        }

        fun runNext() = tasks.removeFirst().run()

        fun runAll() {
            isRunning = true
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
            isRunning = false
        }
    }

    private class FailingOnce(private val storage: StrokeRepository) : StrokeRepository by storage {
        var mustFail = false

        override suspend fun load(page: Page): PageStrokes {
            if (mustFail) {
                mustFail = false
                throw IOException("busy")
            }
            return storage.load(page)
        }
    }

    private fun inkOn(
        repository: StrokeRepository,
        scope: CoroutineScope = this.scope,
        deviceId: suspend () -> UUID = { TEST_DEVICE_ID },
        computing: CoroutineDispatcher = Dispatchers.Unconfined,
    ) =
        NotebookInk(
            repository,
            scope,
            history,
            deviceId,
            now = { 1_000 },
            computing = computing,
        )

    private fun write(
        page: Page = this.page,
        target: NotebookInk.Target = checkNotNull(ink.target(page)),
    ): Stroke =
        checkNotNull(ink.addWetStroke(target, StrokeTool.PEN, INK_COLOR, 500, null, POINTS)).stroke

    private fun holdLoads() = CompletableDeferred<Unit>().also { storage.loadGate = it }

    private fun undo() = runBlocking { history.undo { ink.apply(it as InkEdit) } }

    private fun CoroutineScope.launchPerform(action: suspend () -> InkEdit?) {
        launch { history.perform(action) }
    }

    private fun CoroutineScope.launchUndo() {
        launch { history.undo { ink.apply(it as InkEdit) } }
    }

    private fun saved(page: Page = this.page) = storage.strokes[page.id].orEmpty()

    private fun shown(page: Page = this.page) =
        ink.pageInk(page.id)?.strokes.orEmpty().filter { it.isShown }.map { it.stroke.id }

    private companion object {
        const val INK_COLOR = 0xFF000000.toInt()
        val POINTS =
            StrokePoints(intArrayOf(1_000, 1_234, 5_001), intArrayOf(7, 8, 9), intArrayOf(0, 4, 8))
    }
}
