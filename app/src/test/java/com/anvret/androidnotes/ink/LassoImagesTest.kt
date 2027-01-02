package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.decodeJournal
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The images of a lasso selection, alone or with strokes. At 1 px per mm, with the first page
 * against the left and top edges of the screen.
 */
class LassoImagesTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = FakeStrokeRepository(emptySet())
    private val pages =
        testPages(6).mapIndexed { index, page ->
            if (index == 1) page.withFormat(PageFormat.A5) else page
        }
    private val page = pages[0]

    /** 80 x 60 mm, in the middle at (100, 150): from 60 to 140, and 120 to 180. */
    private val image = image(0)

    /** 20 x 15 mm, above and beside it. */
    private val small = image(1).copy(centerY = 60_000, width = 20_000, height = 15_000)

    init {
        storage.images[page.id] = listOf(image, small)
    }

    private val session = testSession(storage).also { it.showPages() }
    private val lasso = StrokeLasso(session, PolylineHitTest, SIZES)
    private val selection = session.selection

    // Selecting

    @Test
    fun `an image alone, strokes alone and both are selected as the option says`() {
        val stroke = write(80 to 150, 120 to 150)
        selectBoth()
        assertEquals(listOf(stroke.id), selected().strokes.map { it.stroke.id })
        assertEquals(listOf(image), selected().images)

        session.toolSettings = ToolSettings(lassoSelectsImages = false)
        selectBoth()
        assertEquals(listOf(stroke.id), selected().strokes.map { it.stroke.id })
        assertEquals(emptyList<PageImage>(), selected().images)

        session.toolSettings = ToolSettings(lassoMode = LassoMode.ENCLOSED)
        // Around the stroke, inside the image.
        loop(70f, 140f, 130f, 160f)
        assertEquals(1 to 0, selected().run { strokes.size to images.size })

        // Around the other image.
        loop(80f, 45f, 120f, 75f)
        assertEquals(0 to listOf(small), selected().run { strokes.size to images })
        assertTrue(selection.isActive.value)
        assertFalse("no color to change", selection.hasStrokes.value)
        assertNull(selection.color)
        assertEquals("selecting is no edit", 1, storage.savedEdits)
    }

    @Test
    fun `a locked image is never selected, and drops the selection once locked`() {
        session.ink.changeImage(page.id, image.copy(isLocked = true))
        selectBoth()
        assertNull(selection.selected)
        undo()
        selectBoth()
        assertNotNull(selection.selected)
        redo()
        assertNull(selection.selected)
    }

    @Test
    fun `the image of a finger and the selection of the lasso are never there together`() {
        session.images.select(page, image.id)
        selectBoth()
        assertNull(session.images.selected)
        assertNotNull(selection.selected)

        // In the middle of a move, which the stylus then gives up.
        lasso.start(PEN, 100f, 150f)
        lasso.moveTo(120f, 150f)
        session.images.select(page, image.id)
        assertNull(selection.selected)
        lasso.moveTo(130f, 150f)
        lasso.lift(PEN, 130f, 150f, isCanceled = false)
        assertEquals(listOf(image, small), storage.images[page.id])
    }

    // Changing

    @Test
    fun `every action changes strokes and images as one save and one undo step`() {
        val stroke = write(80 to 150, 120 to 160)
        val changes =
            mapOf<String, () -> Unit>(
                "move" to { drag(null, 10f, 20f) },
                "resize" to { drag(SelectionHandle.BOTTOM_RIGHT, 20f, 15f) },
                "turn" to { turn(30.0) },
                "delete" to { selection.delete() },
            )
        for ((name, change) in changes) {
            selectBoth()
            val saves = storage.savedEdits
            change()
            assertEquals(name, 1, storage.savedEdits - saves)
            val strokes = strokes()
            val changed = images()
            assertFalse(name, strokes.any { it.id == stroke.id })
            assertFalse(name, image.look() in changed.map { it.look() })
            assertTrue("$name: the other image", small in changed)
            undo()
            assertNull("$name: undone", selection.selected)
            assertEquals(name, listOf(stroke.id), strokes().map { it.id })
            assertEquals(name, listOf(image, small).map { it.look() }, images().looks())
            redo()
            assertEquals(name, strokes.map { it.id }, strokes().map { it.id })
            assertEquals(name, changed.looks(), images().looks())
            undo()
        }
    }

    @Test
    fun `a move keeps the image under the strokes, and it stays selected to be moved again`() {
        val stroke = write(80 to 150, 120 to 160)
        selectBoth()
        drag(null, 10f, 20f)
        drag(null, 5f, -5f)
        val moved = images()[0]
        assertEquals(115_000 to 165_000, moved.centerX to moved.centerY)
        assertEquals(stroke.points.movedBy(15_000, 15_000), strokes().single().points)
        assertEquals("the same place among the images", image.orderKey, moved.orderKey)
        assertEquals(image.id, moved.id)
        assertEquals(listOf(moved), selected().images)
    }

    @Test
    fun `what is shown during a change is what is saved, for each handle`() {
        write(80 to 150, 120 to 160, width = 3_000)
        for (keepsWidths in listOf(false, true)) {
            session.toolSettings = ToolSettings(lassoScalesWidths = !keepsWidths)
            for (handle in listOf(null) + SelectionHandle.entries) {
                selectBoth()
                val before = selected().images.single()
                grab(handle)
                lasso.moveTo(lastX + 9f, lastY + 7f)
                assertEquals("nothing is saved yet", before, images()[0])
                val shown = selected().shown(before)
                lasso.lift(PEN, lastX + 9f, lastY + 7f, isCanceled = false)
                assertEquals("$handle", shown.look(), images()[0].look())
                assertEquals("the proportions stay", 4 / 3.0, shown.ratio(), 1e-4)
                undo()
            }
        }
    }

    @Test
    fun `strokes and the image keep their place against each other`() {
        // On the two opposite corners of the image.
        write(60 to 120, 140 to 180)
        for (keepsWidths in listOf(false, true)) {
            session.toolSettings = ToolSettings(lassoScalesWidths = !keepsWidths)
            selectBoth()
            drag(SelectionHandle.TOP_LEFT, 20f, 15f)
            turn(20.0)
            val points = strokes().single().points
            val changed = images()[0]
            val radians = changed.rotation.toDouble()
            for ((index, side) in listOf(0 to -0.5, 1 to 0.5)) {
                val x = turnedX(radians, changed.width * side, changed.height * side)
                val y = turnedY(radians, changed.width * side, changed.height * side)
                assertEquals(changed.centerX + x, points.x(index).toDouble(), 3.0)
                assertEquals(changed.centerY + y, points.y(index).toDouble(), 3.0)
            }
            undo()
            undo()
        }
    }

    @Test
    fun `an image alone is resized around the opposite corner of what shows of it`() {
        val cropped = image.copy(crop = ImageCrop(0.5f, 0f, 1f, 0.5f), updatedAt = 5_000)
        session.ink.changeImage(page.id, cropped)
        selection.select(page, emptyList(), listOf(images()[0]))
        for (keepsWidths in listOf(false, true)) {
            session.toolSettings = ToolSettings(lassoScalesWidths = !keepsWidths)
            val before = selected().bounds
            assertEquals(100f, before.left, 0.01f)
            drag(SelectionHandle.BOTTOM_RIGHT, 20f, 15f)
            val after = selected().bounds
            assertEquals(before.left, after.left, 0.01f)
            assertEquals(before.top, after.top, 0.01f)
            assertTrue(after.right > before.right + 10)
        }
    }

    @Test
    fun `an image keeps its smallest size, and strokes do not get smaller without it`() {
        write(80 to 150, 120 to 160)
        for (keepsWidths in listOf(false, true)) {
            session.toolSettings = ToolSettings(lassoScalesWidths = !keepsWidths)
            selectBoth()
            drag(SelectionHandle.BOTTOM_RIGHT, -300f, -300f)
            assertEquals(5_000.0, images()[0].width.toDouble(), 2.0)
            val points = strokes().single().points
            assertEquals("half of the image", 2_500.0, (points.x(1) - points.x(0)).toDouble(), 3.0)
            undo()
        }
    }

    @Test
    fun `an image cannot leave the page, so that it can always be selected again`() {
        loop(50f, 110f, 150f, 190f)
        drag(null, 500f, -500f)
        assertEquals(208_000 to 2_000, images()[0].run { centerX to centerY })
        assertEquals("the frame is cut at the page", 210f, selected().visibleBounds.right, 0f)
        turn(90.0)
        assertTrue(images()[0].centerX <= 208_000)
    }

    @Test
    fun `an interrupted change gives the image its place back`() {
        write(80 to 150, 120 to 160)
        selectBoth()
        grab(null)
        lasso.moveTo(lastX + 30f, lastY + 30f)
        assertEquals(130_000, selected().shown(image).centerX)
        val saves = storage.savedEdits
        // The view goes away, or the notebook is left.
        lasso.cancel()
        assertEquals(image, selected().shown(image))
        assertEquals(saves, storage.savedEdits)
        // The same for a move that ends where it started.
        grab(null)
        lasso.moveTo(lastX + 30f, lastY)
        lasso.lift(PEN, lastX, lastY, isCanceled = false)
        assertEquals(saves, storage.savedEdits)
    }

    @Test
    fun `an undo during a move drops the selection, an edit elsewhere does not`() {
        session.ink.changeImage(page.id, image.movedBy(1_000.0, 0.0, page.size))
        selectBoth()
        grab(null)
        lasso.moveTo(lastX + 30f, lastY)
        session.ink.changeImage(page.id, small.movedBy(1_000.0, 0.0, page.size))
        assertTrue("another image", selected().isMoving)
        undo()
        assertTrue(selected().isMoving)
        undo()
        assertNull("this one is not where it was grabbed", selection.selected)
        lasso.lift(PEN, lastX + 30f, lastY, isCanceled = false)
        assertEquals(image.look(), images()[0].look())
    }

    @Test
    fun `the selection goes away with its image or its page`() {
        loop(50f, 110f, 150f, 190f)
        session.ink.deleteImage(page.id, image)
        assertNull(selection.selected)
        undo()
        loop(50f, 110f, 150f, 190f)
        session.setPages(pages.drop(1))
        assertNull(selection.selected)
    }

    @Test
    fun `a new color changes the strokes and leaves the image as it is`() {
        write(80 to 150, 120 to 160)
        selectBoth()
        assertTrue(selection.hasStrokes.value)
        val saves = storage.savedEdits
        selection.recolor(RED)
        assertEquals(RED, strokes().single().color)
        assertEquals("not even its date", image, images()[0])
        assertEquals("still selected together", listOf(image), selected().images)
        assertEquals(1, storage.savedEdits - saves)

        selection.select(page, emptyList(), listOf(image))
        assertFalse(selection.hasStrokes.value)
        selection.recolor(0)
        assertEquals(1, storage.savedEdits - saves)
        assertNotNull(selection.selected)
    }

    @Test
    fun `nothing is selected nor changed on a read-only page`() {
        storage.readOnlyPages[page.id] = ReadOnlyReason.UNREADABLE
        val other = testSession(storage).also { it.showPages() }
        val stylus = StrokeLasso(other, PolylineHitTest, SIZES)
        assertFalse(stylus.start(PEN, 50f, 110f))
        assertNull(other.selection.selected)
        assertFalse(other.ink.delete(page.id, emptyList(), listOf(image)))
        assertNull(other.ink.add(page.id, emptyList(), listOf(image)))
    }

    // Copy and paste

    @Test
    fun `a paste adds new images over the others, in the same order, as one undo step`() {
        val stroke = write(80 to 150, 120 to 160)
        // Both images, from 45 to 185 mm.
        loop(50f, 45f, 150f, 185f)
        selection.copy()
        assertEquals(
            setOf(image.assetHash, small.assetHash),
            checkNotNull(selection.copied).assets,
        )
        val saves = storage.savedEdits
        assertTrue(selection.paste(page, 105f, 150f))
        assertEquals(1, storage.savedEdits - saves)

        val pasted = images().drop(2)
        assertEquals(pasted, selected().images)
        assertEquals(listOf(image, small).map { it.assetHash }, pasted.map { it.assetHash })
        assertEquals("the keys increase", 4, images().map { it.orderKey }.distinct().size)
        assertEquals(4, images().map { it.id }.distinct().size)
        assertEquals("no change of size", listOf(80_000, 20_000), pasted.map { it.width })
        val distance = pasted[1].centerY - pasted[0].centerY
        assertEquals("together", small.centerY - image.centerY, distance)
        assertEquals(TEST_DEVICE_ID, pasted[0].deviceId)
        assertEquals(2, strokes().size)

        undo()
        assertEquals(listOf(image, small), images())
        assertEquals(listOf(stroke.id), strokes().map { it.id })
        assertNull(selection.selected)
        redo()
        assertEquals(pasted.looks(), images().drop(2).looks())
        assertEquals(2, strokes().size)
    }

    @Test
    fun `an image is pasted on another page, even once it is deleted, and made smaller to fit`() {
        val large = image.copy(centerX = 105_000, width = 200_000, height = 150_000)
        session.ink.changeImage(page.id, large)
        selection.select(page, emptyList(), listOf(images()[0]))
        selection.copy()
        selection.delete()
        assertEquals(listOf(small), images())

        assertTrue(selection.paste(pages[1], 10f, 10f))
        val pasted = storage.images.getValue(pages[1].id).single()
        assertNull(pasted.deletedAt)
        assertEquals("the width of an A5 page", 148_000.0, pasted.width.toDouble(), 2.0)
        assertEquals(4 / 3.0, pasted.ratio(), 1e-4)
        assertEquals(74_000.0, pasted.centerX.toDouble(), 2.0)
        assertEquals(pages[1].id, selected().pageId)
    }

    @Test
    fun `a paste never makes an image smaller than its smallest size`() {
        // As wide as the A4 page, with an image of 6 mm: an A5 page would make it 4.2 mm.
        val tiny = small.copy(centerX = 100_000, centerY = 240_000, width = 6_000, height = 6_000)
        session.ink.changeImage(page.id, tiny)
        write(0 to 250, 210 to 250)
        selection.select(page, session.ink.pageInk(page.id)!!.strokes, listOf(tiny))
        selection.copy()

        assertTrue(selection.paste(pages[1], 74f, 100f))
        val pasted = storage.images.getValue(pages[1].id).single()
        assertEquals(5_000.0, pasted.width.toDouble(), 2.0)
        // Its middle stays on the page, though the stroke is wider than it.
        assertTrue("${pasted.centerX}", pasted.centerX in 2_000..146_000)
    }

    // On disk

    @Test
    fun `a move of strokes and images is one record of the journal, read again as it was`() {
        fun repository() = JournalStrokeRepository(folder.root, Dispatchers.Unconfined)
        val first = testSession(repository()).also { it.showPages() }
        first.ink.add(page.id, listOf(line(80 to 150, 120 to 160)), listOf(image))
        val records = journal().size
        first.selection.select(
            page,
            first.ink.pageInk(page.id)!!.strokes,
            first.ink.pageInk(page.id)!!.images,
        )
        first.selection.moveTo(5_000, 0)
        first.selection.finishMove()
        val last = journal().drop(records).single()
        assertEquals(
            listOf(1, 1, 1),
            listOf(last.added.size, last.deletionChanges.size, last.images.size),
        )

        // Nothing was closed.
        val second = testSession(repository()).also { it.showPages() }
        val read = second.ink.pageInk(page.id)!!
        assertEquals(105_000, read.images.single().centerX)
        assertEquals(85_000, read.strokes.single { it.isShown }.stroke.points.x(0))
    }

    private fun journal(): List<StrokeEdit> =
        decodeJournal(File(folder.root, "${page.notebookId}/${page.id}.journal").readBytes()).edits

    // Helpers

    private var lastX = 0f
    private var lastY = 0f

    private fun EditorSession.showPages() {
        viewport.resize(210, 600, 1.0)
        setPages(this@LassoImagesTest.pages)
        viewport.scrollBy(0f, viewport.pageTopPx(0))
        tool = Tool.LASSO
    }

    private fun selected() = checkNotNull(selection.selected)

    /** Around the first image and what is written on it. */
    private fun selectBoth() = loop(50f, 110f, 150f, 190f)

    private fun loop(left: Float, top: Float, right: Float, bottom: Float) {
        selection.clear()
        lasso.start(PEN, left, top)
        lasso.moveTo(right, top)
        lasso.moveTo(right, bottom)
        lasso.moveTo(left, bottom)
        lasso.lift(PEN, left, bottom, isCanceled = false)
    }

    /** Null for the selection itself. */
    private fun grab(handle: SelectionHandle?) {
        val frame = lasso.frame
        assertTrue(frame.update())
        lastX = if (handle == null) (frame.left + frame.right) / 2 else frame.handleX(handle)
        lastY = if (handle == null) (frame.top + frame.bottom) / 2 else frame.handleY(handle)
        lasso.start(PEN, lastX, lastY)
    }

    private fun drag(handle: SelectionHandle?, dx: Float, dy: Float) {
        grab(handle)
        lasso.moveTo(lastX + dx / 2, lastY + dy / 2)
        lasso.lift(PEN, lastX + dx, lastY + dy, isCanceled = false)
    }

    private fun turn(degrees: Double) {
        grab(SelectionHandle.TURN)
        val frame = lasso.frame
        val radians =
            degrees * PI / 180 + atan2(frame.turnY - frame.pivotY, frame.turnX - frame.pivotX)
        val x = frame.pivotX + (50 * cos(radians)).toFloat()
        val y = frame.pivotY + (50 * sin(radians)).toFloat()
        lasso.moveTo(x, y)
        lasso.lift(PEN, x, y, isCanceled = false)
    }

    /** A dry stroke through these points, in millimeters. */
    private fun write(vararg points: Pair<Int, Int>, width: Int = 500): Stroke {
        val target = checkNotNull(session.ink.target(page))
        val ink = line(*points)
        val stroke = session.ink.addWetStroke(target, StrokeTool.PEN, 0, width, null, ink.points)
        session.ink.dry(setOf(checkNotNull(stroke).stroke.id))
        return stroke.stroke
    }

    private fun line(vararg points: Pair<Int, Int>) =
        stroke(
            1,
            points =
                StrokePoints(
                    IntArray(points.size) { points[it].first * 1_000 },
                    IntArray(points.size) { points[it].second * 1_000 },
                    IntArray(points.size) { it * 8 },
                ),
        )

    private fun undo() = runBlocking {
        session.history.undo { session.ink.apply(it as InkEdit) }
    }

    private fun redo() = runBlocking {
        session.history.redo { session.ink.apply(it as InkEdit) }
    }

    /** As saved, in drawing order. The screen must show the same. */
    private fun images(): List<PageImage> {
        val saved = storage.images[page.id].orEmpty()
        assertEquals(saved, checkNotNull(session.ink.pageInk(page.id)).images)
        return saved.filter { it.deletedAt == null }
    }

    private fun strokes() = storage.strokes[page.id].orEmpty().filter { it.deletedAt == null }

    private fun PageImage.ratio() = width / height.toDouble()

    /** Without what every edit changes. */
    private fun PageImage.look() = copy(updatedAt = 0, deviceId = TEST_DEVICE_ID)

    private fun List<PageImage>.looks() = map { it.look() }

    private companion object {
        /** The pointer of the stylus. */
        const val PEN = 3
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
