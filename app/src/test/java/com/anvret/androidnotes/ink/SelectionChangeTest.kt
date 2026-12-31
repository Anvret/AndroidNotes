package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Resizing, turning, recoloring and copying a selection. At 1 px per mm, with the first page
 * against the left and top edges of the screen.
 */
class SelectionChangeTest {
    private val storage = FakeStrokeRepository(emptySet())
    private val pages =
        testPages(6).mapIndexed { index, page ->
            if (index == 1) page.withFormat(PageFormat.A5) else page
        }
    private val page = pages[0]
    private val session =
        testSession(storage).also {
            it.viewport.resize(210, 600, 1.0)
            it.setPages(pages)
            it.viewport.scrollBy(0f, it.viewport.pageTopPx(0))
            it.tool = Tool.LASSO
        }
    private val lasso = StrokeLasso(session, PolylineHitTest, SIZES)
    private val selection = session.selection

    // Resize

    @Test
    fun `every corner resizes around the opposite one, and keeps the proportions`() {
        for (corner in SelectionHandle.entries - SelectionHandle.TURN) {
            val stroke = write(60 to 100, 100 to 130)
            select(stroke)
            val before = bounds()
            val dx = if (corner.isRight) 20f else -20f
            val dy = if (corner.isBottom) 15f else -15f
            drag(corner, dx, dy)
            val after = bounds()
            assertEquals(1.5f, width(after) / width(before), 0.02f)
            assertEquals(1.5f, height(after) / height(before), 0.02f)
            if (corner.isRight) assertEquals(before.left, after.left, 0.002f)
            else assertEquals(before.right, after.right, 0.002f)
            if (corner.isBottom) assertEquals(before.top, after.top, 0.002f)
            else assertEquals(before.bottom, after.bottom, 0.002f)
            selection.delete()
        }
    }

    @Test
    fun `widths follow the size, unless the option is off`() {
        val stroke = write(60 to 100, 100 to 130, width = 500)
        select(stroke)
        drag(SelectionHandle.BOTTOM_RIGHT, 40.5f, 30.5f)
        assertEquals(1_000, shown().single().width)
        undo()

        session.toolSettings = ToolSettings(lassoScalesWidths = false)
        select(stroke)
        drag(SelectionHandle.BOTTOM_RIGHT, 40f, 30f)
        val copy = shown().single()
        assertEquals(500, copy.width)
        assertEquals(80_000f, (copy.points.x(1) - copy.points.x(0)).toFloat(), 20f)
    }

    @Test
    fun `past the opposite corner, the strokes stay at their smallest size`() {
        val stroke = write(60 to 100, 100 to 130, width = 500)
        select(stroke)
        drag(SelectionHandle.BOTTOM_RIGHT, -120f, -90f)
        val copy = shown().single()
        assertEquals("not turned over", 2f, width(bounds()), 0.05f)
        assertTrue(copy.points.x(1) > copy.points.x(0))
        assertTrue(copy.width >= Stroke.MIN_WIDTH)
        // It can be selected and made larger again.
        drag(SelectionHandle.BOTTOM_RIGHT, 38f, 28.5f)
        assertEquals(40f, width(bounds()), 1.5f)
        assertEquals("its width came back", 500f, shown().single().width.toFloat(), 25f)
    }

    @Test
    fun `thin strokes stop a resize before their width is lost`() {
        val thin = write(60 to 100, 100 to 130, width = 100)
        val wide = write(60 to 110, 100 to 140, width = 1_000)
        select(thin, wide)
        drag(SelectionHandle.BOTTOM_RIGHT, -120f, -90f)
        assertEquals(setOf(Stroke.MIN_WIDTH, 200), shown().map { it.width }.toSet())
    }

    @Test
    fun `a selection does not get larger than its page, nor loses a stroke`() {
        val strokes = listOf(write(10 to 20, 20 to 30), write(90 to 100, 100 to 110))
        select(*strokes.toTypedArray())
        drag(SelectionHandle.BOTTOM_RIGHT, 2_000f, 2_000f)
        assertTrue(width(bounds()) <= 210.01f)
        for (stroke in shown()) {
            val visible = StrokeShape(stroke).visibleParts(page.size)
            assertTrue("each can be selected again", visible.isNotEmpty())
        }
    }

    @Test
    fun `with the widths kept, the opposite corner of the ink stays and the frame fits the ink`() {
        session.toolSettings = ToolSettings(lassoScalesWidths = false)
        for (corner in SelectionHandle.entries - SelectionHandle.TURN) {
            for (away in listOf(30f, -15f)) {
                val wide = write(80 to 130, 120 to 160, width = 20_000)
                val thin = write(75 to 140, 100 to 165, width = 500)
                select(wide, thin)
                val before = bounds()
                grab(corner)
                val dx = if (corner.isRight) away else -away
                val dy = if (corner.isBottom) away * 3 / 4 else -away * 3 / 4
                lasso.moveTo(lastX + dx, lastY + dy)
                val moving = frame().let { listOf(it.left, it.top, it.right, it.bottom) }
                lasso.lift(PEN, lastX + dx, lastY + dy, isCanceled = false)
                val dropped = frame().let { listOf(it.left, it.top, it.right, it.bottom) }
                for (side in 0..3) assertEquals("no jump", moving[side], dropped[side], 0.01f)
                val after = bounds()
                if (corner.isRight) assertEquals(before.left, after.left, 0.002f)
                else assertEquals(before.right, after.right, 0.002f)
                if (corner.isBottom) assertEquals(before.top, after.top, 0.002f)
                else assertEquals(before.bottom, after.bottom, 0.002f)
                assertEquals(away > 0, width(after) > width(before))
                assertEquals(setOf(20_000, 500), shown().map { it.width }.toSet())
                selection.delete()
            }
        }
    }

    @Test
    fun `a wide stroke made small many times with its width kept can be made large again`() {
        session.toolSettings = ToolSettings(lassoScalesWidths = false)
        select(write(80 to 130, 120 to 160, width = 20_000))
        repeat(3) { drag(SelectionHandle.BOTTOM_RIGHT, -150f, -150f) }
        val small = shown().single().points
        assertEquals(2_000f, (small.x(1) - small.x(0)).toFloat(), 2f)
        drag(SelectionHandle.BOTTOM_RIGHT, 38f, 28.5f)
        val large = shown().single().points
        assertEquals(40_000f, (large.x(1) - large.x(0)).toFloat(), 200f)
        assertEquals(30_000f, (large.y(1) - large.y(0)).toFloat(), 200f)
    }

    @Test
    fun `with the widths kept, the ink does not get larger than the page nor leaves it`() {
        session.toolSettings = ToolSettings(lassoScalesWidths = false)
        for (corner in SelectionHandle.entries - SelectionHandle.TURN) {
            val strokes =
                listOf(write(50 to 100, 60 to 120, width = 9_000), write(90 to 90, 99 to 95))
            select(*strokes.toTypedArray())
            val away = if (corner.isRight) 900f else -900f
            drag(corner, away, if (corner.isBottom) 900f else -900f)
            assertTrue(width(bounds()) in 60f..210.01f)
            for (stroke in shown()) {
                assertTrue(StrokeShape(stroke).visibleParts(page.size).isNotEmpty())
            }
            selection.delete()
        }
    }

    @Test
    fun `a dot has only a width to resize, and can be turned`() {
        val dot = write(100 to 100, width = 4_000)
        select(dot)
        drag(SelectionHandle.BOTTOM_RIGHT, 4f, 4f)
        assertEquals(8_000f, shown().single().width.toFloat(), 10f)
        undo()

        session.toolSettings = ToolSettings(lassoScalesWidths = false)
        select(dot)
        drag(SelectionHandle.BOTTOM_RIGHT, 40f, 40f)
        assertEquals(
            "nothing to resize, and it does not move",
            listOf(dot.id),
            shown().map { it.id },
        )
        turn(50.0)
        assertEquals(dot.points, shown().single().points)
    }

    @Test
    fun `a horizontal line is resized and turned`() {
        for (keepsWidths in listOf(false, true)) {
            session.toolSettings = ToolSettings(lassoScalesWidths = !keepsWidths)
            select(write(60 to 100, 100 to 100, width = 1_000))
            val before = bounds()
            drag(SelectionHandle.BOTTOM_RIGHT, 40f, 0f)
            val points = shown().single().points
            assertEquals(80_000f, (points.x(1) - points.x(0)).toFloat(), 1_000f)
            assertEquals(points.y(0), points.y(1))
            assertEquals(before.left, bounds().left, 0.002f)
            assertEquals(before.top, bounds().top, 0.002f)
            turn(90.0)
            val turned = shown().single().points
            assertEquals(turned.x(0), turned.x(1))
            selection.delete()
        }
    }

    @Test
    fun `strokes cut by the edge are resized around the corner that shows`() {
        val stroke = write(-30 to 100, 60 to 130)
        select(stroke)
        drag(SelectionHandle.BOTTOM_RIGHT, -30f, -15f)
        val points = shown().single().points
        assertEquals("half of it", -15_000f, points.x(0).toFloat(), 700f)
        assertEquals(30_000f, points.x(1).toFloat(), 700f)
    }

    // Turn

    @Test
    fun `an angle near a quarter turn becomes exact, whichever way it came`() {
        assertEquals(0.0, snappedAngle(2.0), 0.0)
        assertEquals(0.0, snappedAngle(-2.0), 0.0)
        assertEquals(2.1, snappedAngle(2.1), 1e-9)
        assertEquals(90.0, snappedAngle(88.0), 0.0)
        assertEquals(87.9, snappedAngle(87.9), 1e-9)
        assertEquals(180.0, snappedAngle(181.5), 0.0)
        assertEquals(270.0, snappedAngle(-91.0), 0.0)
        assertEquals(0.0, snappedAngle(719.0), 0.0)
    }

    @Test
    fun `the handle turns the strokes around their center`() {
        val stroke = write(80 to 150, 120 to 150)
        select(stroke)
        turn(30.0)
        val points = shown().single().points
        val dx = 20_000 * cos(PI / 6)
        val dy = 20_000 * sin(PI / 6)
        assertEquals(100_000 - dx, points.x(0).toDouble(), 2.0)
        assertEquals(150_000 - dy, points.y(0).toDouble(), 2.0)
        assertEquals(100_000 + dx, points.x(1).toDouble(), 2.0)
        assertEquals(150_000 + dy, points.y(1).toDouble(), 2.0)
        assertEquals(stroke.width, shown().single().width)
    }

    @Test
    fun `a snapped turn is exact, and the free angle comes back when the stylus goes on`() {
        select(write(80 to 150, 120 to 150))
        grab(SelectionHandle.TURN)
        moveToAngle(89.0)
        assertEquals(90.0, selected().turnedBy, 0.0)
        moveToAngle(93.0)
        assertEquals(93.0, selected().turnedBy, 0.01)
        moveToAngle(91.5)
        lasso.lift(PEN, lastX, lastY, isCanceled = false)
        val points = shown().single().points
        assertEquals(points.x(0), points.x(1))
        assertEquals(40_000, points.y(1) - points.y(0))
    }

    @Test
    fun `after several turns the strokes come back exactly to their first direction`() {
        val stroke = write(80 to 150, 120 to 150, 130 to 170)
        select(stroke)
        turn(37.0)
        drag(null, 10f, 5f)
        turn(120.0)
        assertEquals("the frame is straight", 0f, frame().degrees, 0f)
        // 157 degrees in all: 1.2 degrees short of a whole turn.
        turn(201.8)
        assertEquals(0.0, selected().turn.degrees, 0.0)
        val points = shown().single().points
        for (index in 0 until points.size) {
            assertEquals(stroke.points.x(index) + 10_000f, points.x(index).toFloat(), 4f)
            assertEquals(stroke.points.y(index) + 5_000f, points.y(index).toFloat(), 4f)
        }
    }

    @Test
    fun `a turn near the edge keeps every stroke on the page`() {
        val strokes = List(5) { write(5 to 40 + 40 * it, 8 to 40 + 40 * it) }
        select(*strokes.toTypedArray())
        turn(90.0)
        val shown = shown()
        assertEquals(5, shown.size)
        for (stroke in shown) {
            assertTrue(StrokeShape(stroke).visibleParts(page.size).isNotEmpty())
            assertTrue(stroke.points.x(0) >= 0)
        }
    }

    @Test
    fun `strokes too long for the page stop turning, but can be turned over`() {
        val strokes = List(8) { write(100 to 20 + 35 * it, 110 to 20 + 35 * it) }
        select(*strokes.toTypedArray())
        grab(SelectionHandle.TURN)
        moveToAngle(20.0)
        moveToAngle(90.0)
        assertEquals(20.0, selected().turnedBy, 0.01)
        moveToAngle(180.0)
        assertEquals(180.0, selected().turnedBy, 0.0)
    }

    // Common to all

    @Test
    fun `each change is one edit that keeps the order, undone and redone at once`() {
        val changes =
            listOf<() -> Unit>(
                { drag(SelectionHandle.BOTTOM_RIGHT, 20f, 20f) },
                { turn(45.0) },
                { selection.recolor(RED) },
            )
        val low = write(60 to 100, 100 to 130, tool = StrokeTool.HIGHLIGHTER)
        val high = write(60 to 110, 100 to 140)
        val other = write(60 to 115, 100 to 145)
        val before = setOf(low.id, high.id, other.id)
        for (change in changes) {
            select(low, high)
            change()
            val after = shown()
            assertEquals(3, after.size)
            assertEquals(
                listOf(low, high, other).map { it.orderKey to it.tool },
                after.sortedWith(Stroke.DRAWING_ORDER).map { it.orderKey to it.tool },
            )
            val changed = after.filter { it.id != other.id }.map { it.id }.toSet()
            assertTrue("new strokes", changed.none { it in before })
            assertEquals(changed, selected().strokes.map { it.stroke.id }.toSet())
            undo()
            assertEquals(before, shown().map { it.id }.toSet())
            assertNull(selection.selected)
            redo()
            assertEquals(after.map { it.id }.toSet(), shown().map { it.id }.toSet())
            undo()
        }
    }

    @Test
    fun `every change keeps the opacity of each stroke, and those without one get none`() {
        val changes =
            listOf<() -> Unit>(
                { drag(null, 5f, 5f) },
                { drag(SelectionHandle.BOTTOM_RIGHT, 20f, 20f) },
                {
                    session.toolSettings = ToolSettings(lassoScalesWidths = false)
                    drag(SelectionHandle.BOTTOM_RIGHT, 20f, 20f)
                },
                { turn(45.0) },
                { selection.recolor(RED) },
            )
        val highlighter = StrokeTool.HIGHLIGHTER
        val light = write(60 to 100, 100 to 130, tool = highlighter, opacity = 60)
        val old = write(60 to 110, 100 to 140, tool = highlighter)
        fun opacities() = selected().strokes.map { it.stroke.opacity }
        for (change in changes) {
            select(light, old)
            change()
            assertTrue(selected().strokes.none { it.stroke.id == light.id })
            assertEquals(listOf(60, null), opacities())
            undo()
        }
        select(light, old)
        selection.copy()
        assertTrue(selection.paste(page, 100f, 200f))
        assertEquals(listOf(60, null), opacities())
    }

    @Test
    fun `an interrupted change saves nothing`() {
        val stroke = write(60 to 100, 100 to 130)
        select(stroke)
        for (handle in listOf(SelectionHandle.TOP_LEFT, SelectionHandle.TURN)) {
            grab(handle)
            lasso.moveTo(150f, 180f)
            assertTrue(selected().isMoving)
            assertEquals(listOf(stroke), storage.strokes[page.id])
            lasso.cancel()
            assertFalse(selected().isMoving)
            assertTrue(selected().change.isIdentity)
        }
        // Nor does one that comes back to where it began.
        grab(SelectionHandle.TOP_LEFT)
        val x = lastX
        val y = lastY
        lasso.moveTo(x - 20, y - 20)
        lasso.moveTo(x, y)
        lasso.lift(PEN, x, y, isCanceled = false)
        assertEquals(listOf(stroke), storage.strokes[page.id])
    }

    @Test
    fun `an edit on other strokes does not interrupt a change`() {
        val stroke = write(60 to 100, 100 to 130)
        write(60 to 200, 100 to 200)
        select(stroke)
        grab(SelectionHandle.TURN)
        moveToAngle(30.0)
        undo()
        assertEquals(30.0, selected().turnedBy, 0.01)
        lasso.lift(PEN, lastX, lastY, isCanceled = false)
        assertEquals(30.0, selected().turn.degrees, 0.01)
        assertEquals(1, shown().size)
    }

    // Handles

    @Test
    fun `a tiny selection can be moved, resized and turned at every zoom`() {
        val dot = write(100 to 60, 101 to 60)
        for (zoom in listOf(0.5f, 1f, 4f)) {
            select(dot)
            val factor = (zoom / session.viewport.zoom).toFloat()
            session.viewport.zoomBy(factor, frame().pivotX, frame().pivotY)
            val frame = frame()
            assertTrue(frame.hasHandles)
            val x = (frame.left + frame.right) / 2
            val y = (frame.top + frame.bottom) / 2
            assertNull("the middle moves it", frame.handleAt(x, y))
            assertTrue(frame.contains(x, y))
            for (handle in SelectionHandle.entries) {
                assertEquals(handle, frame.handleAt(frame.handleX(handle), frame.handleY(handle)))
            }
        }
    }

    @Test
    fun `the handles of a page that fills the screen stay on screen`() {
        select(write(0 to 0, 210 to 297))
        val frame = frame()
        assertTrue(frame.left < 0)
        for (handle in SelectionHandle.entries) {
            assertTrue("$handle", frame.handleX(handle) in 2f..208f)
            assertTrue("$handle", frame.handleY(handle) in 2f..598f)
        }
        session.viewport.zoomBy(4f, 100f, 100f)
        val larger = frame()
        for (handle in SelectionHandle.entries) {
            assertEquals(
                handle,
                larger.handleAt(larger.handleX(handle), larger.handleY(handle)),
            )
        }
    }

    @Test
    fun `the handle that turns avoids the toolbar and the edge of the screen`() {
        var toolbar = 0f
        val frame = SelectionFrame(session, SIZES.frame) { _, y -> y < toolbar }
        select(write(80 to 100, 120 to 120))
        assertTrue(frame.update())
        assertTrue("above", frame.turnY < frame.top)
        toolbar = 95f
        assertTrue(frame.update())
        assertTrue("below", frame.turnY > frame.bottom)
        toolbar = 0f
        select(write(80 to 5, 120 to 5))
        assertTrue(frame.update())
        assertTrue("below", frame.turnY > frame.bottom)
    }

    @Test
    fun `a corner under the toolbar can be grabbed next to it`() {
        val stroke = write(60 to 100, 140 to 160)
        select(stroke)
        val toolbar = CoveredArea { x, y -> x in 40f..75f && y in 80f..110f }
        val covered = StrokeLasso(session, PolylineHitTest, SIZES, toolbar)
        assertTrue(covered.frame.update())
        val x = covered.frame.handleX(SelectionHandle.TOP_LEFT)
        val y = covered.frame.handleY(SelectionHandle.TOP_LEFT)
        assertFalse(toolbar.covers(x, y))
        assertEquals(SelectionHandle.TOP_LEFT, covered.frame.handleAt(x, y))
        val before = bounds()
        covered.start(PEN, x, y)
        covered.moveTo(x - 20f, y - 15f)
        covered.lift(PEN, x - 20f, y - 15f, isCanceled = false)
        assertTrue(width(bounds()) > width(before) + 10)
        assertEquals(before.right, bounds().right, 0.002f)
    }

    @Test
    fun `the handle that turns stays away from the center`() {
        // The page is much taller than the screen, and its center is near the top of it.
        select(write(5 to 5, 200 to 290))
        session.viewport.zoomBy(4f, 100f, 148f)
        for (scroll in listOf(0f, 100f, 100f, 100f, 100f, 100f, 100f)) {
            session.viewport.scrollBy(0f, scroll)
            val frame = frame()
            val distance = hypot(frame.turnX - frame.pivotX, frame.turnY - frame.pivotY)
            assertTrue("$distance", distance >= SIZES.frame.turnDistance)
        }
    }

    // Color

    @Test
    fun `a new color keeps the tools, and the same color is no edit`() {
        val pen = write(60 to 100, 100 to 130)
        val highlighter = write(60 to 110, 100 to 140, tool = StrokeTool.HIGHLIGHTER)
        select(pen, highlighter)
        assertEquals(StrokeTool.entries.toSet(), selection.tools)
        selection.recolor(RED)
        val colored = shown()
        assertEquals(setOf(RED), colored.map { it.color }.toSet())
        assertEquals(StrokeTool.entries.toSet(), colored.map { it.tool }.toSet())
        assertEquals(setOf(pen.points, highlighter.points), colored.map { it.points }.toSet())
        selection.recolor(RED)
        assertEquals(colored.map { it.id }.toSet(), shown().map { it.id }.toSet())
        undo()
        assertEquals("only one edit", setOf(pen.id, highlighter.id), shown().map { it.id }.toSet())
    }

    // Copy and paste

    @Test
    fun `each paste adds new strokes on top, in the same order, and selects them`() {
        val low = write(60 to 100, 100 to 130)
        val high = write(60 to 110, 100 to 140)
        assertFalse(selection.hasCopy)
        assertFalse(selection.paste(page, 50f, 50f))
        select(low, high)
        selection.copy()
        val top = write(10 to 10, 20 to 10)
        val pasted =
            List(2) {
                assertTrue(selection.paste(page, 100f, 200f))
                selected().strokes.map { it.stroke }
            }
        val all = listOf(low, high, top) + pasted.flatten()
        assertEquals(all.map { it.id }, shown().sortedWith(Stroke.DRAWING_ORDER).map { it.id })
        assertEquals(7, all.map { it.orderKey }.toSet().size)
        for ((first, second) in pasted) {
            assertEquals(low.points.movedBy(20_000, 80_000), first.points)
            assertEquals(high.points.movedBy(20_000, 80_000), second.points)
        }
        undo()
        assertEquals(all.dropLast(2).map { it.id }.toSet(), shown().map { it.id }.toSet())
        assertNull(selection.selected)
        redo()
        assertEquals(all.map { it.id }.toSet(), shown().map { it.id }.toSet())
    }

    @Test
    fun `strokes erased since are still pasted, on another page`() {
        val stroke = write(60 to 100, 100 to 130)
        select(stroke)
        selection.copy()
        selection.delete()
        val other = pages[2]
        assertTrue(selection.paste(other, 100f, 100f))
        assertEquals(other.id, selected().pageId)
        val pasted = storage.strokes.getValue(other.id).single()
        assertEquals(stroke.width, pasted.width)
        assertNull(pasted.deletedAt)
        assertEquals(emptyList<Stroke>(), shown())
        undo()
        assertNotNull(storage.strokes.getValue(other.id).single().deletedAt)
    }

    @Test
    fun `a paste stays on the page, and is made smaller only if it is larger`() {
        val stroke = write(20 to 20, 60 to 40, width = 500)
        select(stroke)
        selection.copy()
        for ((x, y) in listOf(0f to 0f, 210f to 297f)) {
            assertTrue(selection.paste(page, x, y))
            val box = bounds()
            assertEquals(40.5f, width(box), 0.01f)
            assertTrue(box.left >= -0.01f && box.top >= -0.01f)
            assertTrue(box.right <= 210.01f && box.bottom <= 297.01f)
        }
        val large = write(5 to 5, 205 to 290, width = 1_000)
        select(large)
        selection.copy()
        assertTrue(selection.paste(pages[1], 10f, 10f))
        val box = bounds()
        assertTrue(box.left >= -0.01f && box.top >= -0.01f)
        assertTrue(box.right <= 148.01f && box.bottom <= 210.01f)
        assertTrue(selected().strokes.single().stroke.width in 700..740)
    }

    @Test
    fun `ink hidden beyond the edge does not make a copy smaller`() {
        val stroke = write(-30 to 100, 200 to 130)
        select(stroke)
        selection.copy()
        assertTrue(selection.paste(page, 0f, 115f))
        val copy = selected().strokes.single().stroke
        assertEquals(stroke.width, copy.width)
        assertEquals(stroke.points.x(1) - stroke.points.x(0), copy.points.x(1) - copy.points.x(0))
    }

    @Test
    fun `nothing is pasted on a page that cannot be written on`() {
        select(write(60 to 100, 100 to 130))
        selection.copy()
        session.ink.keepLoaded(emptyList())
        storage.readOnlyPages[pages[1].id] = ReadOnlyReason.UNREADABLE
        session.ink.keepLoaded(pages.take(2))
        assertFalse(selection.paste(pages[1], 50f, 50f))
        assertFalse("not loaded", selection.paste(pages[5], 50f, 50f))
        assertNull(storage.strokes[pages[1].id])
    }

    @Test
    fun `hundreds of strokes are resized and pasted in one edit, in their order`() {
        val strokes = List(300) { write(60 to 50 + it / 3, 100 to 60 + it / 3) }
        select(*strokes.toTypedArray())
        drag(SelectionHandle.BOTTOM_RIGHT, 10f, 25f)
        val resized = shown().sortedWith(Stroke.DRAWING_ORDER)
        assertEquals(strokes.map { it.orderKey }, resized.map { it.orderKey })
        selection.copy()
        assertTrue(selection.paste(page, 100f, 150f))
        val pasted = selected().strokes.map { it.stroke }
        assertEquals(300, pasted.size)
        assertEquals(
            (resized + pasted).map { it.id },
            shown().sortedWith(Stroke.DRAWING_ORDER).map { it.id },
        )
        val onScreen = checkNotNull(session.ink.pageInk(page.id)).strokes
        assertEquals(onScreen.sortedWith(PageStroke.DRAWING_ORDER), onScreen)
        undo()
        undo()
        assertEquals(strokes.map { it.id }.toSet(), shown().map { it.id }.toSet())
    }

    // Helpers

    private var lastX = 0f
    private var lastY = 0f

    private fun frame() = lasso.frame.also { assertTrue(it.update()) }

    private fun selected() = checkNotNull(selection.selected)

    private fun bounds() = selected().bounds

    private fun width(box: MmBox) = box.right - box.left

    private fun height(box: MmBox) = box.bottom - box.top

    private fun select(vararg strokes: Stroke) {
        val ids = strokes.map { it.id }
        val ink = checkNotNull(session.ink.pageInk(page.id))
        selection.select(page, ink.strokes.filter { it.stroke.id in ids })
    }

    /** Null for the strokes themselves. */
    private fun grab(handle: SelectionHandle?) {
        val frame = frame()
        lastX = if (handle == null) (frame.left + frame.right) / 2 else frame.handleX(handle)
        lastY = if (handle == null) (frame.top + frame.bottom) / 2 else frame.handleY(handle)
        lasso.start(PEN, lastX, lastY)
    }

    private fun drag(handle: SelectionHandle?, dx: Float, dy: Float) {
        grab(handle)
        lasso.moveTo(lastX + dx / 2, lastY + dy / 2)
        lasso.lift(PEN, lastX + dx, lastY + dy, isCanceled = false)
    }

    /** To where the handle, grabbed above or below the center, is after this turn. */
    private fun moveToAngle(degrees: Double) {
        val center = selected().turn
        val centerX = (center.centerX / 1_000).toFloat()
        val centerY = (center.centerY / 1_000).toFloat() + session.viewport.pageTopPx(0)
        val radians = degrees * PI / 180 + if (grabbedAbove) -PI / 2 else PI / 2
        lastX = centerX + (50 * cos(radians)).toFloat()
        lastY = centerY + (50 * sin(radians)).toFloat()
        lasso.moveTo(lastX, lastY)
    }

    private val grabbedAbove
        get() = lasso.frame.let { it.turnY < it.pivotY }

    private fun turn(degrees: Double) {
        // From the exact center, which is not always the middle of the frame.
        grab(SelectionHandle.TURN)
        val from = lasso.frame
        val offset = kotlin.math.atan2(from.turnY - from.pivotY, from.turnX - from.pivotX)
        val radians = degrees * PI / 180 + offset
        lastX = from.pivotX + (50 * cos(radians)).toFloat()
        lastY = from.pivotY + (50 * sin(radians)).toFloat()
        lasso.moveTo(lastX, lastY)
        lasso.lift(PEN, lastX, lastY, isCanceled = false)
    }

    /** A dry stroke through these points, in millimeters. */
    private fun write(
        vararg points: Pair<Int, Int>,
        width: Int = 500,
        tool: StrokeTool = StrokeTool.PEN,
        on: Page = page,
        opacity: Int? = null,
    ): Stroke {
        val target = checkNotNull(session.ink.target(on))
        val ink =
            StrokePoints(
                IntArray(points.size) { points[it].first * 1_000 },
                IntArray(points.size) { points[it].second * 1_000 },
                IntArray(points.size) { it * 8 },
            )
        val stroke =
            checkNotNull(session.ink.addWetStroke(target, tool, BLACK, width, ink, opacity))
        session.ink.dry(setOf(stroke.stroke.id))
        return stroke.stroke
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
        val onScreen = checkNotNull(session.ink.pageInk(page.id)).strokes.filter { it.isShown }
        assertEquals(ids(saved), ids(onScreen.map { it.stroke }))
        return saved
    }

    private fun ids(strokes: List<Stroke>): Set<UUID> = strokes.map { it.id }.toSet()

    private companion object {
        const val PEN = 3
        const val BLACK = 0xFF000000.toInt()
        const val RED = 0xFFFF0000.toInt()
        val SIZES =
            LassoSizes(
                SelectionFrameSizes(
                    padding = 4f,
                    minSide = 20f,
                    handleRadius = 2f,
                    handleReach = 6f,
                    turnDistance = 12f,
                ),
                moveSlop = 3f,
                tapSlop = 8f,
            )
    }
}
