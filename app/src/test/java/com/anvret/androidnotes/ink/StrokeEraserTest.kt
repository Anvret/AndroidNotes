package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.Edit
import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.InkEdits
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.decodeJournal
import com.anvret.androidnotes.model.EraserSettings
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** At 1 px per mm, with the first page against the left and top edges of the screen. */
class StrokeEraserTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeStrokeRepository(emptySet())
    private val pages = testPages(6)
    private val session = testSession(storage).also { it.showPages() }
    private val eraser = StrokeEraser(session, PolylineHitTest)

    @Test
    fun `a stroke goes away as soon as it is touched, and is saved at pen up`() {
        val near = write(at = 20)
        val far = write(at = 60)
        assertEquals(listOf(near, far), shown())

        eraser.start(PEN, 50f, 40f)
        eraser.moveTo(50f, 25f)
        assertEquals("2.5 mm of radius", listOf(near, far), shown())
        eraser.moveTo(50f, 22f)

        assertEquals(listOf(far), shown())
        assertEquals("one edit, not finished", emptyList<UUID>(), deleted())
        eraser.finish()
        assertEquals(listOf(near), deleted())
    }

    @Test
    fun `a fast move also erases what is between two points`() {
        val strokes = listOf(write(at = 20), write(at = 60), write(at = 100))
        eraser.start(PEN, 50f, 5f)
        eraser.moveTo(50f, 120f)
        eraser.finish()
        assertEquals(strokes, deleted())
    }

    @Test
    fun `the points of one event are a path, not a box`() {
        val beside = write(at = 20, fromX = 10, toX = 20)
        val corner = write(at = 20, fromX = 70, toX = 90)
        eraser.start(PEN, 80f, 5f)
        eraser.addPoint(80f, 80f)
        eraser.moveTo(12f, 80f)
        eraser.finish()
        assertEquals(listOf(beside), shown())
        assertEquals(listOf(corner), deleted())
    }

    @Test
    fun `the size is on the page, whatever the zoom`() {
        val stroke = write(at = 20)
        setEraser(EraserSettings(size = 20_000))
        session.viewport.zoomBy(2f, 0f, 0f)
        assertEquals(20f, eraser.apply { start(PEN, 150f, 0f) }.radiusPx, 0f)
        eraser.moveTo(100f, 2f * 9)
        assertEquals(listOf(stroke), shown())
        eraser.moveTo(100f, 2f * 11)
        eraser.finish()
        assertEquals(listOf(stroke), deleted())
    }

    @Test
    fun `with the option, the pen is never erased`() {
        write(at = 20)
        val highlighter = write(at = 20, tool = StrokeTool.HIGHLIGHTER)
        setEraser(EraserSettings(highlighterOnly = true))
        sweep()
        assertEquals(listOf(highlighter), deleted())
    }

    @Test
    fun `a gesture is one edit, undone and redone at once`() {
        val strokes = listOf(write(at = 20), write(at = 60))
        val other = write(at = 200)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        eraser.moveTo(50f, 80f)
        eraser.finish()

        undo()
        assertEquals(strokes + other, shown())
        redo()
        assertEquals(listOf(other), shown())
        undo()
        undo()
        assertEquals("the stroke written before", strokes, shown())
    }

    @Test
    fun `an undo asked during the gesture waits for its end, and undoes all of it`() {
        val strokes = listOf(write(at = 20), write(at = 60))
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        CoroutineScope(Dispatchers.Unconfined).launch {
            session.history.undo { applyInk(it) }
        }
        eraser.moveTo(50f, 80f)
        assertEquals(emptyList<UUID>(), shown())

        eraser.finish()
        assertEquals(strokes, shown())
    }

    @Test
    fun `a gesture that touches nothing is no edit`() {
        write(at = 20)
        undo()
        eraser.start(PEN, 50f, 60f)
        eraser.moveTo(60f, 60f)
        eraser.finish()
        assertTrue(session.history.state.value.canRedo)
        assertFalse(session.history.state.value.canUndo)
        // Nothing holds the history.
        redo()
        assertEquals(1, shown().size)
    }

    @Test
    fun `a gesture over two pages is one edit`() {
        val first = write(at = 280)
        val second = write(pages[1], at = 10)
        eraser.start(PEN, 50f, 270f)
        eraser.moveTo(50f, 270f + 60)
        eraser.finish()
        assertEquals(listOf(first), deleted())
        assertEquals(listOf(second), deleted(pages[1]))

        undo()
        assertEquals(listOf(first), shown())
        assertEquals(listOf(second), shown(pages[1]))
        redo()
        assertEquals(emptyList<UUID>(), shown() + shown(pages[1]))
    }

    @Test
    fun `an undo over two pages does nothing if one of them cannot be read`() {
        write(at = 280)
        write(pages[1], at = 10)
        eraser.start(PEN, 50f, 270f)
        eraser.moveTo(50f, 270f + 60)
        eraser.finish()
        // Only the first one stays loaded.
        session.ink.keepLoaded(pages.take(1))
        storage.failure = IOException("broken")

        assertThrows(IOException::class.java) { undo() }

        assertEquals(1, deleted().size)
        assertEquals(1, deleted(pages[1]).size)
        assertTrue(session.history.state.value.canUndo)
    }

    @Test
    fun `ink cut by the edge of the page is not touched beside it`() {
        // The page is 210 mm wide.
        val stroke = write(at = 20, fromX = 200, toX = 260)
        eraser.start(PEN, 240f, 10f)
        eraser.moveTo(240f, 40f)
        assertEquals(listOf(stroke), shown())
        eraser.moveTo(205f, 20f)
        eraser.finish()
        assertEquals(listOf(stroke), deleted())
    }

    @Test
    fun `hidden ink is not touched by a path that touched the page elsewhere`() {
        // The page is 297 mm high.
        val stroke = writeLine(50 to 280, 50 to 330)
        eraser.start(PEN, 100f, 290f)
        eraser.addPoint(60f, 318f)
        eraser.moveTo(50f, 325f)
        assertEquals(listOf(stroke), shown())
        eraser.addPoint(60f, 318f)
        eraser.addPoint(60f, 290f)
        eraser.moveTo(51f, 290f)
        assertEquals(emptyList<UUID>(), shown())
    }

    @Test
    fun `a tip over the edge only touches what shows`() {
        // The page is 210 mm wide: the ink enters it at 40 mm from the top.
        val stroke = writeLine(212 to 20, 212 to 40, 205 to 40)
        setEraser(EraserSettings(size = 10_000))
        eraser.start(PEN, 208f, 20f)
        eraser.addPoint(208f, 25f)
        eraser.moveTo(208f, 30f)
        assertEquals(listOf(stroke), shown())
        eraser.moveTo(208f, 36f)
        assertEquals(emptyList<UUID>(), shown())
    }

    @Test
    fun `only the pointer that erases ends the gesture, whatever the tool is now`() {
        val stroke = write(at = 20)
        eraser.start(PEN, 50f, 10f)
        session.tool = Tool.PEN
        eraser.lift(PEN + 1, 50f, 60f, isCanceled = false)
        assertTrue("the palm", eraser.isErasing)
        assertEquals(listOf(stroke), shown())
        eraser.lift(PEN, 50f, 30f, isCanceled = false)
        assertFalse(eraser.isErasing)
        assertEquals(listOf(stroke), deleted())
    }

    @Test
    fun `the last place of a cancelled pointer does not count`() {
        val first = write(at = 20)
        val second = write(at = 60)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        eraser.lift(PEN, 50f, 80f, isCanceled = true)
        assertFalse(eraser.isErasing)
        assertEquals(listOf(first), deleted())
        assertEquals(listOf(second), shown())
    }

    @Test
    fun `a gesture made while an undo waits for its page is the next edit`() {
        val near = write(at = 20)
        val far = write(pages[1], at = 100)
        session.ink.keepLoaded(pages.take(1))
        // The undo reads the page again.
        val gate = CompletableDeferred<Unit>().also { storage.loadGate = it }
        CoroutineScope(Dispatchers.Unconfined).launch {
            session.history.undo { applyInk(it) }
        }
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        eraser.finish()
        assertEquals("saved without waiting", listOf(near), deleted())
        assertTrue(deleted(pages[1]).isEmpty())

        gate.complete(Unit)
        assertEquals(listOf(far), deleted(pages[1]))
        undo()
        assertEquals(listOf(near), shown())
        assertEquals(listOf(far), deleted(pages[1]))
    }

    @Test
    fun `with a slop, a tap erases nothing but a gesture erases from its start`() {
        write(at = 40)
        val eraser = StrokeEraser(session, PolylineHitTest)
        eraser.start(PEN, 50f, 40f, slopPx = 3f)
        eraser.moveTo(51f, 41f)
        eraser.lift(PEN, 51f, 41f, isCanceled = false)
        assertFalse(eraser.isErasing)
        assertEquals(1, shown().size)

        eraser.start(PEN, 50f, 40f, slopPx = 3f)
        eraser.moveTo(50f, 42f)
        assertEquals(1, shown().size)
        eraser.moveTo(50f, 70f)
        assertEquals(0, shown().size)
        eraser.lift(PEN, 50f, 70f, isCanceled = false)

        write(at = 40)
        eraser.start(PEN, 50f, 40f)
        assertEquals("the next gesture has no slop", 0, shown().size)
    }

    @Test
    fun `a page is prepared once, and again only when its ink changed`() {
        val prepared = mutableListOf<HitPreparation>()
        val eraser = eraserPreparing(prepared)
        repeat(2) { eraser.prepare() }
        eraser.start(PEN, 50f, 50f)
        eraser.finish()
        assertEquals(1, prepared.size)

        val stroke = write(at = 20)
        eraser.prepare()
        assertEquals(2, prepared.size)
        assertTrue("replaced", prepared[0].isCanceled)
        assertEquals(listOf(stroke), prepared[1].computed())

        setEraser(EraserSettings(highlighterOnly = true))
        eraser.prepare()
        assertEquals(emptyList<UUID>(), prepared[2].computed())
    }

    @Test
    fun `a gesture does not prepare its page at each stroke erased`() {
        write(at = 20)
        write(at = 60)
        val prepared = mutableListOf<HitPreparation>()
        val eraser = eraserPreparing(prepared)
        eraser.start(PEN, 50f, 10f)
        for (y in listOf(30f, 80f)) {
            eraser.moveTo(50f, y)
            eraser.prepare()
        }
        assertEquals(1, prepared.size)
        assertFalse(prepared[0].isCanceled)
    }

    @Test
    fun `a page that leaves the screen is given up, and prepared again when it comes back`() {
        write(at = 20)
        val prepared = mutableListOf<HitPreparation>()
        val eraser = eraserPreparing(prepared)
        eraser.prepare()
        session.viewport.scrollToPage(2)
        session.onViewportChanged()
        eraser.prepare()
        assertTrue(prepared[0].isCanceled)
        assertEquals("nothing more is computed", emptyList<UUID>(), prepared[0].computed())
        assertFalse(prepared.last().isCanceled)

        session.viewport.scrollToPage(0)
        session.onViewportChanged()
        val before = prepared.size
        eraser.prepare()
        assertTrue(prepared.drop(before).any { it.computed().size == 1 })

        eraser.cancelPreparation()
        assertTrue("another tool, or no view", prepared.all { it.isCanceled })
        eraser.prepare()
        assertFalse(prepared.last().isCanceled)
    }

    @Test
    fun `a preparation starts with what is on screen and stops when canceled`() {
        val far = write(at = 200)
        val near = write(at = 20)
        val ink = checkNotNull(session.ink.pageInk(pages[0].id))
        val preparation = HitPreparation(ink, MmBox(0f, 0f, 210f, 100f), onlyTool = null)
        assertEquals(listOf(near, far), preparation.computed())

        val computed = mutableListOf<UUID>()
        preparation.forEachStroke {
            computed += it.stroke.id
            preparation.isCanceled = true
        }
        assertEquals(listOf(near), computed)
    }

    /** With only the first page on screen. */
    private fun eraserPreparing(prepared: MutableList<HitPreparation>): StrokeEraser {
        session.viewport.resize(210, 200, 1.0)
        val hitTest =
            object : StrokeHitTest by PolylineHitTest {
                override fun prepare(preparation: HitPreparation) {
                    prepared += preparation
                }
            }
        return StrokeEraser(session, hitTest)
    }

    private fun HitPreparation.computed() =
        mutableListOf<UUID>().also { ids -> forEachStroke { ids += it.stroke.id } }

    @Test
    fun `a wet stroke that is erased never becomes dry`() {
        val target = checkNotNull(session.ink.target(pages[0]))
        val wet =
            checkNotNull(session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(20)))
        sweep()
        session.ink.dry(setOf(wet.stroke.id))
        assertEquals(emptyList<UUID>(), shown())
        assertEquals(listOf(wet.stroke.id), deleted())
    }

    @Test
    fun `a read-only page keeps its strokes, the next one does not`() {
        val session = testSession(storage)
        storage.strokes[pages[0].id] = listOf(stroke(at = 280))
        storage.strokes[pages[1].id] = listOf(stroke(at = 10))
        storage.readOnlyPages[pages[0].id] = ReadOnlyReason.UNREADABLE
        session.showPages()
        val eraser = StrokeEraser(session, PolylineHitTest)
        eraser.start(PEN, 50f, 270f)
        eraser.moveTo(50f, 270f + 60)
        eraser.finish()
        assertTrue(deleted().isEmpty())
        assertEquals(1, deleted(pages[1]).size)
    }

    @Test
    fun `a page still being read is erased only once it is read`() {
        val session = testSession(storage)
        val stored = stroke(at = 20)
        storage.strokes[pages[0].id] = listOf(stored)
        val gate = CompletableDeferred<Unit>().also { storage.loadGate = it }
        session.showPages()
        val eraser = StrokeEraser(session, PolylineHitTest)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        gate.complete(Unit)
        assertTrue(deleted().isEmpty())
        eraser.moveTo(50f, 10f)
        eraser.finish()
        assertEquals(listOf(stored.id), deleted())
    }

    @Test
    fun `an interrupted gesture ends, and what it erased can be undone`() {
        val stroke = write(at = 20)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        // The end never came.
        eraser.start(PEN, 50f, 100f)
        assertEquals(listOf(stroke), deleted())
        eraser.finish()
        undo()
        assertEquals(listOf(stroke), shown())
    }

    @Test
    fun `an undo brings back hundreds of strokes in one edit`() {
        val strokes = List(600) { write(at = 1 + it % 280) }
        setEraser(EraserSettings(size = 20_000))
        eraser.start(PEN, 50f, 0f)
        for (y in 10..290 step 10) eraser.moveTo(50f, y.toFloat())
        eraser.finish()
        assertEquals(600, deleted().size)
        undo()
        assertEquals(strokes, shown())
    }

    @Test
    fun `a page unloaded and read again during the gesture keeps what is erased`() {
        val stroke = write(at = 20)
        val other = write(at = 60)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        session.ink.keepLoaded(emptyList())
        session.ink.keepLoaded(pages.take(1))
        assertEquals(listOf(other), shown())
        eraser.moveTo(50f, 80f)
        eraser.finish()
        assertEquals(setOf(stroke, other), deleted().toSet())
        undo()
        assertEquals(listOf(stroke, other), shown())
    }

    @Test
    fun `a gesture that ends while its page is read again, or not loaded, is saved`() {
        val stroke = write(at = 20)
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        session.ink.keepLoaded(emptyList())
        val gate = CompletableDeferred<Unit>().also { storage.loadGate = it }
        session.ink.keepLoaded(pages.take(1))
        eraser.finish()
        assertEquals(listOf(stroke), deleted())
        gate.complete(Unit)
        assertEquals(emptyList<UUID>(), shown())

        undo()
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        session.ink.keepLoaded(emptyList())
        eraser.finish()
        assertEquals(listOf(stroke), deleted())
    }

    @Test
    fun `a page that turns out to be damaged during the gesture gets its strokes back`() {
        val stroke = write(at = 20)
        var refused = 0
        session.ink.onStrokeRefused = { refused++ }
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        session.ink.keepLoaded(emptyList())
        storage.readOnlyPages[pages[0].id] = ReadOnlyReason.UNREADABLE
        session.ink.keepLoaded(pages.take(1))
        // Would fail if something was saved.
        eraser.finish()
        assertEquals(listOf(stroke), shown())
        assertEquals(1, refused)
        // The only edit is the stroke: the history is not blocked.
        assertThrows(IOException::class.java) { undo() }
    }

    @Test
    fun `the time of a stroke always increases`() {
        write(at = 20)
        // The clock of the test never moves.
        val times = mutableListOf(updatedAt())
        repeat(2) {
            sweep()
            times += updatedAt()
            undo()
            times += updatedAt()
        }
        assertEquals(times.distinct().sorted(), times)
    }

    @Test
    fun `leaving or stopping saves the gesture before the compaction`() {
        val stroke = write(at = 20)
        for (leave in listOf(session.ink::compact, session.ink::close)) {
            eraser.start(PEN, 50f, 10f)
            eraser.moveTo(50f, 30f)
            storage.compactedPages.clear()
            storage.onCompact = { assertEquals(listOf(stroke), deleted()) }
            leave()
            assertTrue(pages[0].id in storage.compactedPages)
            storage.onCompact = {}
            // The view says it later.
            eraser.finish()
            undo()
            assertEquals(emptyList<UUID>(), deleted())
        }
    }

    @Test
    fun `a gesture is one record for each page, and is not on disk before its end`() = runBlocking {
        val files = JournalStrokeRepository(folder.root)
        val session = testSession(files).also { it.showPages() }
        while (session.loadedPages.any { session.ink.pageInk(pages[it].id) == null }) delay(1)
        for ((page, at) in listOf(0 to 270, 0 to 280, 1 to 10, 1 to 20)) {
            val target = checkNotNull(session.ink.target(pages[page]))
            session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(at))
        }
        val eraser = StrokeEraser(session, PolylineHitTest)
        eraser.start(PEN, 50f, 260f)
        for (y in 265..335 step 5) eraser.moveTo(50f, y.toFloat())
        while (journal(pages[0]).size < 2 || journal(pages[1]).size < 2) delay(1)
        delay(50)
        // What an app killed now finds.
        for (page in pages.take(2)) {
            assertEquals(2, journal(page).size)
            val reopened = JournalStrokeRepository(folder.root).load(page).strokes
            assertTrue(reopened.size == 2 && reopened.all { it.deletedAt == null })
        }

        eraser.finish()
        while (journal(pages[0]).size < 3 || journal(pages[1]).size < 3) delay(1)

        for (page in pages.take(2)) {
            assertEquals(2, journal(page).drop(2).single().deletionChanges.size)
            val reopened = JournalStrokeRepository(folder.root)
            assertTrue(reopened.load(page).strokes.all { it.deletedAt != null })
            assertTrue("it has received ink", reopened.hasInk(page))
        }
    }

    private fun journal(page: Page): List<StrokeEdit> {
        val file = File(folder.root, "${page.notebookId}/${page.id}.journal")
        return if (file.exists()) decodeJournal(file.readBytes()).edits else emptyList()
    }

    private fun updatedAt() = storage.strokes.getValue(pages[0].id).single().updatedAt

    private fun EditorSession.showPages() {
        viewport.resize(210, 600, 1.0)
        setPages(this@StrokeEraserTest.pages)
        // Without the gap above the first page.
        viewport.scrollBy(0f, viewport.pageTopPx(0))
        assertEquals(0f, viewport.pageLeftPx(0), 0.01f)
    }

    private fun StrokeEraser.moveTo(x: Float, y: Float) {
        addPoint(x, y)
        erase()
    }

    /** Over all the strokes written at 20 mm. */
    private fun sweep() {
        eraser.start(PEN, 50f, 10f)
        eraser.moveTo(50f, 30f)
        eraser.finish()
    }

    private fun setEraser(settings: EraserSettings) {
        session.toolSettings = ToolSettings(eraser = settings)
    }

    /** A dry horizontal line, [at] millimeters from the top of the page. */
    private fun write(
        page: Page = pages[0],
        at: Int,
        fromX: Int = 10,
        toX: Int = 100,
        tool: StrokeTool = StrokeTool.PEN,
    ): UUID {
        val target = checkNotNull(session.ink.target(page))
        val stroke = session.ink.addWetStroke(target, tool, 0, 500, null, line(at, fromX, toX))
        return checkNotNull(stroke).stroke.id.also { session.ink.dry(setOf(it)) }
    }

    /** Dry, on the first page, in millimeters. */
    private fun writeLine(vararg pointsMm: Pair<Int, Int>): UUID {
        val points =
            StrokePoints(
                IntArray(pointsMm.size) { pointsMm[it].first * 1_000 },
                IntArray(pointsMm.size) { pointsMm[it].second * 1_000 },
                IntArray(pointsMm.size) { it * 8 },
            )
        val target = checkNotNull(session.ink.target(pages[0]))
        val stroke = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, points)
        return checkNotNull(stroke).stroke.id.also { session.ink.dry(setOf(it)) }
    }

    private fun line(at: Int, fromX: Int = 10, toX: Int = 100) =
        StrokePoints(
            intArrayOf(fromX * 1_000, toX * 1_000),
            intArrayOf(at * 1_000, at * 1_000),
            intArrayOf(0, 8),
        )

    private fun stroke(at: Int): Stroke {
        val source = FakeStrokeRepository(emptySet())
        val ink = testSession(source).ink.apply { keepLoaded(pages.take(1)) }
        ink.addWetStroke(checkNotNull(ink.target(pages[0])), StrokeTool.PEN, 0, 500, null, line(at))
        return source.strokes.getValue(pages[0].id).single()
    }

    private fun undo() = runBlocking { session.history.undo { applyInk(it) } }

    private fun redo() = runBlocking { session.history.redo { applyInk(it) } }

    private suspend fun applyInk(edit: Edit) =
        when (edit) {
            is InkEdits -> session.ink.apply(edit.edits)
            else -> session.ink.apply(edit as InkEdit)
        }

    private fun shown(page: Page = pages[0]) =
        session.ink.pageInk(page.id)?.strokes.orEmpty().filter { it.isShown }.map { it.stroke.id }

    private fun deleted(page: Page = pages[0]) =
        storage.strokes[page.id].orEmpty().filter { it.deletedAt != null }.map { it.id }

    private companion object {
        /** The pointer of the stylus. */
        const val PEN = 3
    }
}
