package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.decodeJournal
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ToolSettings
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** At 1 px per mm, with the first page against the left and top edges of the screen. */
class StrokeLassoTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeStrokeRepository(emptySet())
    private val pages = testPages(6)
    private val page = pages[0]
    private val session = testSession(storage).also { it.showPages() }
    private val lasso = lassoOn(session)

    @Test
    fun `a loop selects strokes once the stylus is up`() {
        val inside = write(at = 40)
        write(at = 100)
        startLoop(20f, 20f, 80f, 20f, 80f, 60f, 20f, 60f)
        assertNull(session.selection.selected)
        lasso.lift(PEN, 20f, 60f, isCanceled = false)

        assertEquals(listOf(inside.id), selectedIds())
        assertTrue(session.selection.isActive.value)
        assertFalse(lasso.isActive)
        assertEquals("selecting is no edit", 2, storage.strokes.getValue(page.id).size)
    }

    @Test
    fun `the option of the lasso is used`() {
        val inside = write(at = 40)
        write(at = 50, toX = 150)
        session.toolSettings = ToolSettings(lassoMode = LassoMode.ENCLOSED)
        select()
        assertEquals(listOf(inside.id), selectedIds())
        session.toolSettings = ToolSettings(lassoMode = LassoMode.TOUCHED)
        lasso.tap(150f, 200f)
        select()
        assertEquals(2, selectedIds().size)
    }

    @Test
    fun `an empty loop, a tap and an interrupted loop select nothing`() {
        write(at = 40)
        lasso.loop(100f, 100f, 150f, 100f, 150f, 150f)
        assertNull(session.selection.selected)
        lasso.tap(40f, 40f)
        assertNull(session.selection.selected)
        startLoop(20f, 20f, 80f, 20f, 80f, 60f, 20f, 60f)
        lasso.lift(PEN, 20f, 60f, isCanceled = true)
        assertNull(session.selection.selected)
        assertFalse(lasso.isActive)
        // On the background, beside the pages.
        lasso.loop(300f, 20f, 20f, 20f, 20f, 60f)
        assertNull(session.selection.selected)
        assertFalse(session.selection.isActive.value)
    }

    @Test
    fun `a move is one edit, undone and redone at once`() {
        val strokes = listOf(write(at = 30), write(at = 40, tool = StrokeTool.HIGHLIGHTER))
        val other = write(at = 100)
        select()
        drag(10f, 25f)

        val copies = shown() - other
        assertEquals(2, copies.size)
        for (old in strokes) {
            val copy = copies.single { it.orderKey == old.orderKey }
            assertNotSame(old.id, copy.id)
            assertFalse(old.id == copy.id)
            assertEquals(old.points.movedBy(10_000, 25_000), copy.points)
            assertEquals(old.copy(id = copy.id, points = copy.points), copy)
        }
        assertEquals("they stay selected", copies.map { it.id }.toSet(), selectedIds().toSet())

        undo()
        assertEquals((strokes + other).map { it.id }.toSet(), shownIds().toSet())
        assertNull("its strokes are gone", session.selection.selected)
        redo()
        assertEquals((copies + other).toSet().map { it.id }.toSet(), shownIds().toSet())
        undo()
        undo()
        assertEquals("the stroke written before", strokes.map { it.id }.toSet(), shownIds().toSet())
    }

    @Test
    fun `the same pictures are used for a second move`() {
        write(at = 40)
        select()
        val lifted = checkNotNull(session.selection.selected).lifted
        drag(10f, 20f)
        drag(-3f, 5f)
        val selected = checkNotNull(session.selection.selected)
        assertSame(lifted, selected.lifted)
        assertEquals(7f, selected.lifted.xMm, 0f)
        assertEquals(25f, selected.lifted.yMm, 0f)
        // What stays in place is the page without the selected strokes, before and after.
        assertEquals(emptyList<PageStroke>(), lifted.base.strokes.filter { it.isShown })
    }

    @Test
    fun `during a move nothing is saved, and the strokes follow the stylus`() {
        val stroke = write(at = 40)
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(51f, 41f)
        assertFalse("too close", session.selection.selected!!.isMoving)
        lasso.moveTo(60f, 70f)
        val selected = checkNotNull(session.selection.selected)
        assertTrue(selected.isMoving)
        assertEquals(10f, selected.lifted.xMm, 0f)
        assertEquals(30f, selected.lifted.yMm, 0f)
        assertEquals(listOf(stroke), storage.strokes[page.id])
        lasso.moveTo(51f, 40f)
        assertEquals("no slop once it moves", 1f, selected.lifted.xMm, 0f)
    }

    @Test
    fun `a move that ends where it started is no edit`() {
        write(at = 40)
        undo()
        redo()
        val before = storage.strokes[page.id]
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        lasso.moveTo(50f, 40f)
        lasso.lift(PEN, 50f, 40f, isCanceled = false)
        lasso.tap(50f, 40f)
        assertEquals(before, storage.strokes[page.id])
        assertEquals("a tap inside keeps it", 1, selectedIds().size)
        undo()
        assertEquals("the last edit is the stroke", emptyList<Stroke>(), shown())
    }

    @Test
    fun `an interrupted move saves nothing and puts the strokes back`() {
        val stroke = write(at = 40)
        select()
        val interruptions =
            listOf({ lasso.cancel() }, { lasso.lift(PEN, 90f, 90f, isCanceled = true) })
        for (interrupt in interruptions) {
            lasso.start(PEN, 50f, 40f)
            lasso.moveTo(60f, 70f)
            interrupt()
            assertFalse(lasso.isActive)
            assertEquals(listOf(stroke), storage.strokes[page.id])
            val selected = checkNotNull(session.selection.selected)
            assertFalse(selected.isMoving)
            assertEquals(0f, selected.lifted.xMm, 0f)
        }
    }

    @Test
    fun `another pointer does not end the move`() {
        write(at = 40)
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        lasso.lift(PEN + 1, 0f, 0f, isCanceled = false)
        assertTrue(lasso.isActive)
    }

    @Test
    fun `a stroke goes past the edge but part of it stays, and comes back whole`() {
        // From 10 to 70 mm: its middle is at 40.
        val stroke = write(at = 40)
        select()
        drag(-100f, 0f)
        val copy = shown().single()
        assertTrue("cut", copy.points.x(0) < 0)
        assertTrue("still there", copy.points.x(copy.points.size - 1) >= 2_000)
        // Again and again: it does not creep out.
        repeat(3) {
            drag(-100f, 0f)
            assertTrue(shown().single().points.x(copy.points.size - 1) >= 2_000)
        }
        val dx = stroke.points.x(0) - shown().single().points.x(0)
        lasso.start(PEN, 5f, 40f)
        lasso.moveTo(5f + dx / 1_000f, 40f)
        lasso.lift(PEN, 5f + dx / 1_000f, 40f, isCanceled = false)
        assertEquals(stroke.points, shown().single().points)
    }

    @Test
    fun `a delete is one edit`() {
        val strokes = listOf(write(at = 30), write(at = 40))
        val other = write(at = 100)
        select()
        session.selection.delete()
        assertEquals(listOf(other.id), shownIds())
        assertFalse(session.selection.isActive.value)

        undo()
        assertEquals((strokes + other).map { it.id }, shownIds())
        assertNull(session.selection.selected)
        redo()
        assertEquals(listOf(other.id), shownIds())
        session.selection.delete()
        assertEquals("nothing is selected", listOf(other.id), shownIds())
    }

    @Test
    fun `landing outside or choosing another tool drops the selection`() {
        write(at = 40)
        session.tool = Tool.LASSO
        select()
        lasso.tap(150f, 150f)
        assertNull(session.selection.selected)

        select()
        session.tool = Tool.LASSO
        assertEquals("the same tool", 1, selectedIds().size)
        session.tool = Tool.PEN
        assertNull(session.selection.selected)
    }

    @Test
    fun `another tool chosen during a gesture gives it up`() {
        val stroke = write(at = 40)
        session.tool = Tool.LASSO
        startLoop(5f, 20f, 80f, 20f, 80f, 60f, 5f, 60f)
        session.tool = Tool.PEN
        lasso.lift(PEN, 5f, 60f, isCanceled = false)
        assertNull(session.selection.selected)
        assertFalse(lasso.isActive)

        session.tool = Tool.LASSO
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        session.tool = Tool.PEN
        lasso.lift(PEN, 60f, 70f, isCanceled = false)
        assertNull(session.selection.selected)
        assertEquals(listOf(stroke), storage.strokes[page.id])
    }

    @Test
    fun `a selection made with a button can still be changed, then gives the pen back`() {
        val stroke = write(at = 40)
        selectWithButton()
        assertEquals(Tool.LASSO, session.tools.tool.value)

        assertTrue(lasso.isOnSelection(50f, 40f))
        assertEquals(Landing.TOOL, land(isOnSelection = true))
        drag(10f, 25f)
        assertEquals(stroke.points.movedBy(10_000, 25_000), shown().single().points)
        assertEquals(Tool.LASSO, session.tools.tool.value)

        assertFalse(lasso.isOnSelection(150f, 150f))
        assertEquals(Landing.TOOL_UNLESS_TAP, land(isOnSelection = false))
        assertNull(session.selection.selected)
        assertEquals(Tool.PEN, session.tools.tool.value)
        assertEquals("nothing left to drop", Landing.TOOL, land(isOnSelection = false))
    }

    @Test
    fun `without the selection on screen, nothing is taken for a tap`() {
        write(at = 40)
        selectWithButton()
        assertTrue(lasso.isSelectionVisible)
        // Its page is still on screen.
        session.viewport.scrollBy(0f, 150f)
        session.onViewportChanged()
        assertEquals(0, session.visiblePageIndex(page.id))
        assertFalse(lasso.isSelectionVisible)

        assertEquals(Landing.TOOL, session.land(isOnSelection = false, lasso.isSelectionVisible))
        assertNull(session.selection.selected)
    }

    @Test
    fun `the page is prepared when the loop starts, even without a frame before`() {
        write(at = 40)
        val prepared = mutableListOf<HitPreparation>()
        val hitTest =
            object : StrokeHitTest by PolylineHitTest {
                override fun prepare(preparation: HitPreparation) {
                    prepared += preparation
                }
            }
        StrokeLasso(session, hitTest, SIZES).start(PEN, 5f, 20f)
        assertEquals(session.ink.pageInk(page.id), prepared.first().ink)
    }

    @Test
    fun `the eraser button drops the selection when it acts`() {
        write(at = 40)
        selectWithButton()
        session.tools.updateButtons(eraser = true, lasso = false)
        assertEquals("not yet", 1, selectedIds().size)
        assertEquals(Landing.TOOL, land(isOnSelection = true))
        assertNull(session.selection.selected)
        assertEquals(Tool.ERASER, session.tools.tool.value)
    }

    @Test
    fun `the lasso button still held draws another loop`() {
        write(at = 40)
        selectWithButton()
        session.tools.updateButtons(eraser = false, lasso = true)
        assertEquals(Landing.TOOL, land(isOnSelection = false))
        assertEquals(Tool.LASSO, session.tools.tool.value)
    }

    @Test
    fun `a tool chosen in the toolbar drops a selection made with a button`() {
        write(at = 40)
        selectWithButton()
        session.tool = Tool.PEN
        assertNull("even the tool it already had", session.selection.selected)
        assertEquals(Tool.PEN, session.tools.tool.value)
    }

    @Test
    fun `a loop goes on when its button is released or another tool is chosen`() {
        val stroke = write(at = 40)
        session.tools.updateButtons(eraser = false, lasso = true)
        startLoop(5f, 20f, 80f, 20f)
        session.tools.startGesture()
        session.tools.updateButtons(eraser = false, lasso = false)
        session.tool = Tool.HIGHLIGHTER
        lasso.moveTo(80f, 60f)
        lasso.moveTo(5f, 60f)
        lasso.lift(PEN, 5f, 60f, isCanceled = false)
        session.tools.endGesture(isInterrupted = false)

        assertEquals(listOf(stroke.id), selectedIds())
        session.selection.delete()
        assertEquals(Tool.HIGHLIGHTER, session.tools.tool.value)
    }

    @Test
    fun `a selection dropped during its move ends the move`() {
        val stroke = write(at = 40)
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        undo()
        assertNull(session.selection.selected)
        lasso.moveTo(65f, 75f)
        lasso.lift(PEN, 65f, 75f, isCanceled = false)
        assertFalse(lasso.isActive)
        assertEquals(stroke.id, storage.strokes.getValue(page.id).single().id)
    }

    @Test
    fun `an edit on other strokes keeps the selection and its move`() {
        val stroke = write(at = 40)
        val other = write(at = 100)
        select()
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        undo()
        val selected = checkNotNull(session.selection.selected)
        assertTrue(selected.isMoving)
        assertEquals(10f, selected.lifted.xMm, 0f)
        assertEquals(emptyList<PageStroke>(), selected.lifted.base.strokes.filter { it.isShown })
        lasso.lift(PEN, 60f, 70f, isCanceled = false)

        val saved = storage.strokes.getValue(page.id)
        assertEquals(setOf(stroke.id, other.id), saved.filter { it.deletedAt != null }.ids())
        assertEquals(stroke.points.movedBy(10_000, 30_000), shown().single().points)
    }

    @Test
    fun `a wet stroke can be moved, and shows once at its new place`() {
        val target = checkNotNull(session.ink.target(page))
        val wet = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(40, 10, 70))
        select()
        assertEquals(1, selectedIds().size)
        drag(10f, 20f)
        // Ink hands it over only now.
        session.ink.dry(setOf(checkNotNull(wet).stroke.id))
        val shown = checkNotNull(session.ink.pageInk(page.id)).strokes.filter { it.isShown }
        assertEquals(selectedIds(), shown.map { it.stroke.id })
        val lifted = checkNotNull(session.selection.selected).lifted
        assertEquals("ready for the next move", 1, lifted.strokes.strokes.count { it.isShown })
    }

    @Test
    fun `the selection goes away with its page`() {
        write(at = 40)
        select()
        session.setPages(pages.drop(1))
        assertNull(session.selection.selected)

        session.setPages(pages)
        session.viewport.scrollBy(0f, session.viewport.pageTopPx(0))
        select()
        assertEquals(1, selectedIds().size)
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        session.viewport.scrollBy(0f, 5_000f)
        session.onViewportChanged()
        assertNull("unloaded", session.selection.selected)
        lasso.moveTo(60f, 80f)
        assertFalse(lasso.isActive)
        assertEquals(1, storage.strokes.getValue(page.id).size)
    }

    @Test
    fun `the selection follows its page when another one is added before`() {
        write(at = 40)
        select()
        val frame = lasso.frame
        assertTrue(frame.update())
        val top = frame.top
        session.setPages(testPages(1, page.notebookId) + pages)
        assertTrue(frame.update())
        assertEquals("the page read stays in place", top, frame.top, 0.1f)
        assertEquals(1, selectedIds().size)
    }

    @Test
    fun `the frame is cut at the edges of the page`() {
        write(at = 40, fromX = 150, toX = 260)
        select(140f, 20f, 205f, 60f)
        assertTrue(lasso.frame.update())
        assertEquals("210 mm and the padding", 218f, lasso.frame.right, 0.1f)
    }

    @Test
    fun `a page read-only or being read is not selected`() {
        write(at = 40)
        val readOnly = pages[1]
        session.ink.keepLoaded(emptyList())
        storage.readOnlyPages[readOnly.id] = ReadOnlyReason.UNREADABLE
        session.ink.keepLoaded(pages.take(3))
        assertFalse(lasso.start(PEN, 50f, 350f))
        assertFalse(lasso.isActive)

        session.ink.keepLoaded(emptyList())
        storage.loadGate = CompletableDeferred()
        session.ink.keepLoaded(pages.take(1))
        select()
        assertNull(session.selection.selected)
    }

    @Test
    fun `a page is prepared while the lasso is chosen`() {
        val stroke = write(at = 40)
        val prepared = mutableListOf<HitPreparation>()
        val hitTest =
            object : StrokeHitTest by PolylineHitTest {
                override fun prepare(preparation: HitPreparation) {
                    if (preparation.ink.strokes.isNotEmpty()) prepared += preparation
                }
            }
        val lasso = StrokeLasso(session, hitTest, SIZES)
        repeat(2) { lasso.prepare() }
        assertEquals(stroke.id, prepared.single().ink.strokes.single().stroke.id)
        lasso.cancelPreparation()
        assertTrue(prepared.single().isCanceled)
    }

    @Test
    fun `a move is one record in the journal`() = runBlocking {
        val files = JournalStrokeRepository(folder.root)
        val session = testSession(files).also { it.showPages() }
        while (session.loadedPages.any { session.ink.pageInk(pages[it].id) == null }) delay(1)
        val target = checkNotNull(session.ink.target(page))
        for (at in listOf(30, 40)) {
            val stroke =
                session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(at, 10, 70))
            session.ink.dry(setOf(checkNotNull(stroke).stroke.id))
        }
        val lasso = lassoOn(session)
        lasso.loop(5f, 20f, 80f, 20f, 80f, 60f, 5f, 60f)
        lasso.start(PEN, 50f, 40f)
        lasso.moveTo(60f, 70f)
        lasso.lift(PEN, 60f, 70f, isCanceled = false)
        while (journal(page).size < 3) delay(1)

        val record = journal(page).drop(2).single()
        assertEquals(2, record.added.size)
        assertEquals(2, record.deletionChanges.size)
        val reopened = JournalStrokeRepository(folder.root).load(page).strokes
        assertEquals(2, reopened.count { it.deletedAt == null })
        assertEquals(4, reopened.size)
    }

    @Test
    fun `a selection goes over the ruler as if it was not there`() {
        val stroke = write(at = 40)
        select()
        showRuler(xMm = 60.0, yMm = 60.0)
        drag(10f, 20f)
        val moved = shown().single()
        assertEquals(stroke.points.x(0) + 10_000, moved.points.x(0))
        assertEquals(stroke.points.y(0) + 20_000, moved.points.y(0))
    }

    @Test
    fun `a tap beside the ruler drops the selection of a button and leaves no ink`() {
        write(at = 40)
        selectWithButton()
        showRuler(xMm = 60.0, yMm = 200.0)
        // 2 mm from the edge: the dot snaps to it.
        val x = 60f
        val y = 200f - Ruler.WIDTH_MM.toFloat() / 2 - 2
        assertEquals(Landing.TOOL_UNLESS_TAP, land(isOnSelection = false))
        assertNull(session.selection.selected)
        assertEquals(Tool.PEN, session.tools.tool.value)

        val guide = RulerGuide()
        val recorder = StrokeRecorder().apply { start(0f, 0f, 1.0, 0) }
        assertTrue(guide.start(session.ruler, session.viewport, 0.5, x, y))
        for (step in 0..2) {
            guide.move(x + step * 0.5f, y + step)
            recorder.add(guide.xPx, guide.yPx, step * 50L, 0.5f, 0f, 0f)
        }
        assertTrue(guide.isGuided)
        assertTrue(recorder.isTap(slopPx = 3f, timeMs = 200))
    }

    @Test
    fun `a stylus refused under the ruler drops that selection and leaves the buttons alone`() {
        write(at = 40)
        session.tools.mode = StylusButtonMode.PRESS
        selectWithButton()
        showRuler(xMm = 60.0, yMm = 200.0)
        land(isOnSelection = false)
        assertNull(session.selection.selected)
        assertFalse(RulerGuide().start(session.ruler, session.viewport, 0.5, 60f, 200f))

        // No gesture started, so its end does not use a press made meanwhile.
        session.tools.updateButtons(eraser = true, lasso = false)
        session.tools.updateButtons(eraser = false, lasso = false)
        session.tools.endGesture(isInterrupted = false)
        assertEquals(Tool.ERASER, session.tools.tool.value)
    }

    /** Horizontal, with its center at a place of the first page. */
    private fun showRuler(xMm: Double, yMm: Double) {
        session.showRuler(true)
        val layout = session.viewport.layout
        session.ruler.moveTo(layout.leftMm(0) + xMm, layout.topMm(0) + yMm)
    }

    private fun journal(page: Page): List<StrokeEdit> {
        val file = File(folder.root, "${page.notebookId}/${page.id}.journal")
        return if (file.exists()) decodeJournal(file.readBytes()).edits else emptyList()
    }

    private fun lassoOn(session: EditorSession) = StrokeLasso(session, PolylineHitTest, SIZES)

    private fun EditorSession.showPages() {
        viewport.resize(210, 600, 1.0)
        setPages(this@StrokeLassoTest.pages)
        // Without the gap above the first page.
        viewport.scrollBy(0f, viewport.pageTopPx(0))
    }

    /** What is written at 30, 40 and 50 mm. */
    private fun select() = select(5f, 20f, 80f, 60f)

    private fun land(isOnSelection: Boolean) =
        session.land(isOnSelection, isSelectionVisible = true)

    /** The lasso button is pressed for a loop, then released. */
    private fun selectWithButton() {
        session.tools.updateButtons(eraser = false, lasso = true)
        land(isOnSelection = false)
        startLoop(5f, 20f, 80f, 20f, 80f, 60f, 5f, 60f)
        session.tools.startGesture()
        lasso.lift(PEN, 5f, 60f, isCanceled = false)
        session.tools.endGesture(isInterrupted = false)
        session.tools.updateButtons(eraser = false, lasso = false)
        assertEquals(1, selectedIds().size)
    }

    private fun select(left: Float, top: Float, right: Float, bottom: Float) =
        lasso.loop(left, top, right, top, right, bottom, left, bottom)

    private fun startLoop(vararg points: Float) {
        lasso.start(PEN, points[0], points[1])
        for (index in 2 until points.size step 2) lasso.moveTo(points[index], points[index + 1])
    }

    private fun StrokeLasso.loop(vararg points: Float) {
        start(PEN, points[0], points[1])
        for (index in 2 until points.size step 2) moveTo(points[index], points[index + 1])
        lift(PEN, points[points.size - 2], points.last(), isCanceled = false)
    }

    private fun StrokeLasso.tap(x: Float, y: Float) = loop(x, y, x + 1, y)

    /** Grabs the selection in the middle of its frame. */
    private fun drag(dx: Float, dy: Float) {
        assertTrue(lasso.frame.update())
        val x = (lasso.frame.left + lasso.frame.right) / 2
        val y = (lasso.frame.top + lasso.frame.bottom) / 2
        lasso.start(PEN, x, y)
        lasso.moveTo(x + dx / 2, y + dy / 2)
        lasso.lift(PEN, x + dx, y + dy, isCanceled = false)
    }

    /** A dry horizontal line, [at] millimeters from the top of the page. */
    private fun write(
        at: Int,
        fromX: Int = 10,
        toX: Int = 70,
        tool: StrokeTool = StrokeTool.PEN,
    ): Stroke {
        val target = checkNotNull(session.ink.target(page))
        val stroke = session.ink.addWetStroke(target, tool, 0, 500, null, line(at, fromX, toX))
        session.ink.dry(setOf(checkNotNull(stroke).stroke.id))
        return stroke.stroke
    }

    /** A point every 10 mm. */
    private fun line(at: Int, fromX: Int, toX: Int): StrokePoints {
        val xs = (fromX..toX step 10).toList()
        return StrokePoints(
            IntArray(xs.size) { xs[it] * 1_000 },
            IntArray(xs.size) { at * 1_000 },
            IntArray(xs.size) { it * 8 },
        )
    }

    private fun undo() = runBlocking {
        session.history.undo { session.ink.apply(it as InkEdit) }
    }

    private fun redo() = runBlocking {
        session.history.redo { session.ink.apply(it as InkEdit) }
    }

    /** As saved. The screen must show the same. */
    private fun shown(): List<Stroke> {
        val saved = storage.strokes[page.id].orEmpty().filter { it.deletedAt == null }
        assertEquals(saved.ids(), shownIds().toSet())
        return saved
    }

    private fun shownIds() =
        checkNotNull(session.ink.pageInk(page.id))
            .strokes
            .filter { it.isShown }
            .map { it.stroke.id }

    private fun selectedIds() = session.selection.selected?.strokes.orEmpty().map { it.stroke.id }

    private fun List<Stroke>.ids(): Set<UUID> = map { it.id }.toSet()

    private companion object {
        /** The pointer of the stylus. */
        const val PEN = 3
        val FRAME =
            SelectionFrameSizes(
                8f,
                minSide = 20f,
                handleRadius = 2f,
                handleReach = 4f,
                turnDistance = 10f,
            )
        val SIZES = LassoSizes(FRAME, moveSlop = 3f, tapSlop = 8f)
    }
}
