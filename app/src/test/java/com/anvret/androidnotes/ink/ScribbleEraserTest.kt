package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.decodeJournal
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.File
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The lines go across the page. The scribbles go up and down, 12 mm high, from 40 to 46 mm. */
class ScribbleEraserTest {
    @get:Rule val folder = TemporaryFolder()

    private val worker = Worker()
    private val storage = FakeStrokeRepository(emptySet())
    private val page = testPages(1)[0]
    private var session = openOn(storage)

    @Test
    fun `a scribble deletes itself and all the ink it touches, one undo brings it all back`() {
        val pen = line(at = 21)
        val highlighter = line(at = 24, tool = StrokeTool.HIGHLIGHTER)
        val far = line(at = 40)
        val scribble = scribble(at = 20)
        assertEquals(listOf(far), left())

        undo()
        assertEquals(setOf(pen, highlighter, far, scribble), left().toSet())
        // Like any stroke, once it is ordinary ink again.
        undo()
        assertEquals(setOf(pen, highlighter, far), left().toSet())
        redo()
        redo()
        assertEquals(listOf(far), left())
    }

    @Test
    fun `a stroke that follows the ruler never erases, the same one without it does`() {
        val line = line(at = 21)
        showRuler(edgeAt = 27)
        // Against the ruler at each pass, then back and forth along its edge.
        val against = writeWithRuler(List(9) { 40f + it * 0.75f to if (it % 2 == 0) 16f else 28f })
        val along = writeWithRuler(List(9) { (if (it % 2 == 0) 20f else 60f) to 26f + it % 3 })
        assertEquals(listOf(line, against, along), left())

        // Near the ruler, but free.
        showRuler(edgeAt = 29)
        writeWithRuler(List(9) { 40f + it * 0.75f to if (it % 2 == 0) 16f else 28f })
        assertFalse(line in left())
    }

    @Test
    fun `only the pen scribbles, and only while the setting is on`() {
        val line = line(at = 21)
        val highlighter = scribble(at = 20, tool = StrokeTool.HIGHLIGHTER)
        session.scribbleToErase = false
        val pen = scribble(at = 20)
        assertEquals(setOf(line, highlighter, pen), left().toSet())
    }

    @Test
    fun `the dot of an erased letter goes away with it, and comes back with it`() {
        val letter = line(at = 21)
        val dot = dot(x = 60.0, y = 16.0)
        val scribble = scribble(at = 20)
        assertEquals(emptyList<UUID>(), left())
        undo()
        assertEquals(setOf(letter, dot, scribble), left().toSet())
    }

    @Test
    fun `a dot closer to a letter that stays, far away, or a small letter stays`() {
        line(at = 21)
        val other = line(at = 32)
        val dotOfOther = dot(x = 60.0, y = 29.0)
        val far = dot(x = 60.0, y = 10.0)
        val small = write(circle(x = 70.0, y = 18.0, radius = 1.0), StrokeTool.PEN)
        scribble(at = 20)
        assertEquals(setOf(other, dotOfOther, far, small), left().toSet())
    }

    @Test
    fun `a scribble that touches nothing stays, as one edit`() {
        val far = line(at = 40)
        val scribble = scribble(at = 20)
        assertEquals(listOf(far, scribble), left())
        undo()
        assertEquals(listOf(far), left())
    }

    @Test
    fun `ink hidden beyond the page is not touched`() {
        val hidden = line(at = -5)
        val shown = line(at = 1)
        val scribble = scribble(at = -4)
        assertTrue(hidden in left())
        assertFalse(shown in left() || scribble in left())
    }

    @Test
    fun `a scribble that only touches ink with its ends fills a shape, and stays`() {
        val ground = line(at = 28)
        val grass = scribble(at = 20)
        assertEquals(listOf(ground, grass), left())
    }

    @Test
    fun `a scribble also erases what it only touches with its ends`() {
        val touched = line(at = 28)
        val target = line(at = 21)
        scribble(at = 20)
        assertFalse(touched in left() || target in left())
    }

    @Test
    fun `a second scribble goes away too when the first one erased all before it`() {
        line(at = 21)
        worker.isHeld = true
        scribble(at = 20)
        scribble(at = 20)
        worker.finish()
        assertEquals(emptyList<UUID>(), left())
        undo()
        assertEquals("the second", 1, left().size)
    }

    @Test
    fun `an undo asked before the end of the search undoes the erasure`() {
        val line = line(at = 21)
        worker.isHeld = true
        val scribble = scribble(at = 20)
        CoroutineScope(Dispatchers.Unconfined).launch {
            session.history.undo { session.ink.apply(it as InkEdit) }
        }
        assertEquals("not yet", listOf(line, scribble), left())
        worker.finish()
        assertEquals(listOf(line, scribble), left())
        assertTrue(session.history.state.value.canRedo)

        redo()
        assertEquals(emptyList<UUID>(), left())
    }

    @Test
    fun `ink written during the search stays`() {
        line(at = 21)
        worker.isHeld = true
        scribble(at = 20)
        val next = line(at = 22)
        worker.finish()
        assertEquals(listOf(next), left())
        undo()
        assertEquals("the last stroke", emptyList<UUID>(), left())
        undo()
        assertEquals(2, left().size)
    }

    @Test
    fun `ink erased during the search is not brought back by the undo of the scribble`() {
        val erased = line(at = 21)
        val touched = line(at = 24)
        worker.isHeld = true
        val scribble = scribble(at = 20)
        val gesture = session.ink.startErasing()
        gesture.erase(page, strokes().filter { it.stroke.id == erased })
        worker.finish()
        gesture.finish()
        assertEquals(emptyList<UUID>(), left())

        undo()
        assertEquals("the eraser", listOf(erased), left())
        redo()
        undo()
        undo()
        assertEquals(setOf(erased, touched, scribble), left().toSet())
    }

    @Test
    fun `nothing is deleted if the page is left or damaged during the search`() {
        line(at = 21)
        for (reason in listOf(null, ReadOnlyReason.UNREADABLE)) {
            worker.isHeld = true
            scribble(at = 20)
            val before = left()
            session.ink.keepLoaded(emptyList())
            if (reason != null) {
                storage.readOnlyPages[page.id] = reason
                session.ink.keepLoaded(listOf(page))
            }
            worker.finish()
            assertEquals(before, left())
            session.ink.keepLoaded(listOf(page))
        }
    }

    @Test
    fun `a scribble on a page still being read is ordinary ink`() {
        val line = line(at = 21)
        session = openOn(storage) { storage.loadGate = it }
        val scribble = scribble(at = 20)
        storage.loadGate?.complete(Unit)
        assertEquals(listOf(line, scribble), left())
    }

    @Test(timeout = 20_000)
    fun `the scribble is on disk as ink before the search, and the erasure is one record`() =
        runBlocking {
            session = openOn(JournalStrokeRepository(folder.root))
            while (session.ink.pageInk(page.id) == null) delay(1)
            val touched = listOf(line(at = 21), line(at = 24))
            worker.isHeld = true
            val scribble = scribble(at = 20)
            while (journal().size < 3) delay(1)
            // What an app killed now finds.
            assertEquals((touched + scribble).toSet(), onDisk().toSet())

            worker.finish()
            while (journal().size < 4) delay(1)
            val record = journal().last()
            assertTrue(record.added.isEmpty())
            assertEquals(
                (touched + scribble).toSet(),
                record.deletionChanges.map { it.strokeId }.toSet(),
            )
            assertEquals(emptyList<UUID>(), onDisk())
        }

    /** Keeps the work given to it while [isHeld]. */
    private class Worker : CoroutineDispatcher() {
        var isHeld = false
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (isHeld) tasks += block else block.run()
        }

        fun finish() {
            isHeld = false
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    private fun openOn(
        repository: StrokeRepository,
        holdLoad: ((CompletableDeferred<Unit>) -> Unit)? = null,
    ): EditorSession {
        holdLoad?.invoke(CompletableDeferred())
        return testSession(repository, computing = worker).apply {
            scribbleToErase = true
            ink.keepLoaded(listOf(page))
        }
    }

    private fun line(at: Int, tool: StrokeTool = StrokeTool.PEN): UUID =
        write(
            StrokePoints(
                intArrayOf(10_000, 100_000),
                intArrayOf(at * 1_000, at * 1_000),
                intArrayOf(0, 300),
            ),
            tool,
        )

    /** A dot is a very small line. */
    private fun dot(x: Double, y: Double): UUID {
        val xs = IntArray(5) { (x * 1_000).toInt() + it * 100 }
        return write(
            StrokePoints(xs, IntArray(5) { (y * 1_000).toInt() }, IntArray(5) { it * 4 }),
            StrokeTool.PEN,
        )
    }

    private fun circle(x: Double, y: Double, radius: Double) =
        StrokePoints(
            IntArray(25) { ((x + radius * cos(it * PI / 12)) * 1_000).toInt() },
            IntArray(25) { ((y + radius * sin(it * PI / 12)) * 1_000).toInt() },
            IntArray(25) { it * 4 },
        )

    /** 4 back-and-forths, from 4 mm above [at] to 8 mm below. */
    private fun scribble(at: Int, tool: StrokeTool = StrokeTool.PEN): UUID =
        write(
            StrokePoints(
                IntArray(9) { 40_000 + it * 750 },
                IntArray(9) { at * 1_000 + if (it % 2 == 0) -4_000 else 8_000 },
                IntArray(9) { it * 100 },
            ),
            tool,
        )

    /** Horizontal, with its upper edge at this height of the page. */
    private fun showRuler(edgeAt: Int) {
        session.viewport.resize(2100, 3200, 10.0)
        session.setPages(listOf(page))
        session.showRuler(true)
        val layout = session.viewport.layout
        session.ruler.moveTo(
            layout.leftMm(0) + 50,
            layout.topMm(0) + edgeAt + Ruler.WIDTH_MM / 2,
        )
    }

    /** With points in millimeters, one every 100 ms, through the ruler as the stylus does it. */
    private fun writeWithRuler(points: List<Pair<Float, Float>>): UUID {
        val viewport = session.viewport
        val left = viewport.pageLeftPx(0)
        val top = viewport.pageTopPx(0)
        val guide = RulerGuide()
        val recorder = StrokeRecorder().apply { start(left, top, viewport.pixelsPerMm, 0) }
        for ((index, point) in points.withIndex()) {
            val x = left + point.first * 10
            val y = top + point.second * 10
            if (index == 0) assertTrue(guide.start(session.ruler, viewport, 0.5, x, y))
            guide.move(x, y)
            recorder.add(guide.xPx, guide.yPx, index * 100L, 0.5f, 0f, 0f)
        }
        return write(recorder.toPoints(), StrokeTool.PEN, guide.isGuided)
    }

    /** As the stylus does it. */
    private fun write(points: StrokePoints, tool: StrokeTool, isGuided: Boolean = false): UUID {
        val wetLayer =
            object : WetLayer<Int> {
                override fun finish(key: Int) = Unit

                override fun cancel(key: Int) = Unit
            }
        val scribbles = ScribbleEraser(session) { PolylineHitTest }
        val writer = StrokeWriter(session.ink, wetLayer, scribbles::onStrokeFinished)
        writer.start(1, 0, checkNotNull(session.ink.target(page)), tool, 0, 500, null)
        return checkNotNull(writer.finish(points, 1_000, canBeScribble = !isGuided)).stroke.id
    }

    private fun undo() = runBlocking { session.history.undo { session.ink.apply(it as InkEdit) } }

    private fun redo() = runBlocking { session.history.redo { session.ink.apply(it as InkEdit) } }

    private fun strokes() = session.ink.pageInk(page.id)?.strokes.orEmpty()

    /** The strokes that are saved and not deleted, in the order they were written. */
    private fun left(): List<UUID> =
        storage.strokes[page.id].orEmpty().filter { it.deletedAt == null }.map { it.id }

    private fun journal() =
        File(folder.root, "${page.notebookId}/${page.id}.journal").let {
            if (it.exists()) decodeJournal(it.readBytes()).edits else emptyList()
        }

    private suspend fun onDisk(): List<UUID> =
        JournalStrokeRepository(folder.root)
            .load(page)
            .strokes
            .filter { it.deletedAt == null }
            .map { it.id }
}
