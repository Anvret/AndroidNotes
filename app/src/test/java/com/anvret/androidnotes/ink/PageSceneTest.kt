package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a page shows while its strokes move, at 1 px per mm: one tile covers it. Here an image is
 * the set of the strokes it shows, and [frame] returns them all, with their place.
 */
class PageSceneTest {
    private val session = testSession().also { it.setPages(testPages(1)) }
    private val page = session.pages[0]
    private val area = page.size.toBox()
    private val ink
        get() = checkNotNull(session.ink.pageInk(page.id))

    private val a = write(at = 40)
    private val b = write(at = 80)
    private var scene = PageScene<Set<UUID>>(area, ink, 1f)

    @Test
    fun `a moved stroke shows at its new place until the page shows it, then once`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        assertEquals(setOf(b at 0, a at 10), frame())

        session.selection.finishMove()
        assertEquals("the page is late", setOf(b at 0, a at 10), frame())
        val copy = selected()
        assertEquals(setOf(b at 0, copy at 0), frame(drawn = true))
        assertEquals("nothing is left", setOf(b at 0, copy at 0), frame())
    }

    @Test
    fun `without the parts, the strokes stay in place until the page shows the move`() {
        frame(drawn = true)
        select(a)
        session.selection.moveTo(10_000, 0)
        assertEquals(setOf(a at 0, b at 0), frame())
        session.selection.finishMove()
        repeat(2) { assertEquals(setOf(a at 0, b at 0), frame()) }
        assertEquals(setOf(b at 0, selected() at 0), frame(drawn = true))
    }

    @Test
    fun `turned strokes stay turned until the page shows them, then once`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        val before = checkNotNull(scene.parts)
        session.selection.turnBy(90.0)
        frame()
        // Its center, at 40 mm, does not move.
        val center = lastView.layers.last().change
        assertEquals(40.0, center.mapX(40.0, 40.0), 1e-6)
        assertEquals(60.0, center.mapY(60.0, 40.0), 1e-6)

        session.selection.finishMove()
        val held = frame().map { it.id }.toSet()
        assertEquals("the page is late", setOf(a, b), held)
        assertTrue(lastView.layers.last().change.isSameAs(center))
        assertSame(before, lastView.parts)
        val copy = selected()
        assertEquals(setOf(b at 0, copy at 0), frame(drawn = true))
        assertTrue("straight", checkNotNull(mark()).change.isIdentity)

        // The next turn starts from there.
        session.selection.turnBy(-90.0)
        frame()
        assertEquals(20.0, lastView.layers.last().change.mapX(40.0, 20.0), 1e-6)
    }

    @Test
    fun `a new color shows in one frame`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.recolor(0xFFFF0000.toInt())
        assertEquals("the page is late", setOf(a at 0, b at 0), frame())
        assertEquals(setOf(selected() at 0, b at 0), frame(drawn = true))
    }

    @Test
    fun `the strokes stay marked after a turn and a new color`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        val before = checkNotNull(scene.parts)
        session.selection.turnBy(90.0)
        frame()
        session.selection.finishMove()
        frame()
        assertSame("the page is late", before.strokes, mark()?.ink)
        draw(scene.page)
        frame()
        assertSame("the new strokes are late", before.strokes, mark()?.ink)
        frame(drawn = true)
        frame()
        val turned = checkNotNull(scene.parts)
        assertSame(turned.strokes, mark()?.ink)

        session.selection.recolor(0xFFFF0000.toInt())
        frame()
        draw(scene.page)
        frame()
        assertSame(turned.strokes, mark()?.ink)
        // They would not follow a move.
        session.selection.moveTo(5_000, 0)
        frame()
        session.selection.cancelMove()
        frame()
        assertSame(scene.parts?.strokes, mark()?.ink)
    }

    @Test
    fun `hundreds of pasted strokes show once, when the page is ready`() {
        frame(drawn = true)
        select(a)
        session.selection.copy()
        val many = List(300) { ink.strokes.first().stroke }
        checkNotNull(session.ink.add(page.id, many))
        val waiting = frame()
        assertTrue(waiting.containsAll(setOf(a at 0, b at 0)))
        assertEquals(302, frame(drawn = true).size)
    }

    @Test
    fun `a picture drawn during a resize is used until the page is ready`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        val live = checkNotNull(scene.parts).live
        session.selection.resizeBy(SelectionHandle.BOTTOM_RIGHT, 40_000, 0, keepsWidths = true)
        frame()
        val change = lastView.layers.last().change
        val lifted = checkNotNull(session.selection.selected).lifted.strokes
        val request = checkNotNull(live.request(lifted, change, true, area))
        assertNull("not drawn yet", lastView.layers.last().livePicture)
        assertTrue(live.deliver(request, setOf(a)))
        session.selection.finishMove()
        frame()
        assertNotNull(lastView.layers.last().livePicture)
        frame(drawn = true)
        assertNull(lastView.layers.last().livePicture)
    }

    @Test
    fun `an interrupted resize forgets its picture`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        val live = checkNotNull(scene.parts).live
        session.selection.resizeBy(SelectionHandle.BOTTOM_RIGHT, 40_000, 0, keepsWidths = true)
        frame()
        val late = checkNotNull(live.request(ink, lastView.layers.last().change, true, area))
        session.selection.cancelMove()
        assertEquals(setOf(a at 0, b at 0), frame())
        assertTrue(late.isCanceled)
        assertNull(live.picture)
    }

    @Test
    fun `another selection just after a move leaves the moved strokes in place`() {
        moveA()
        select(b)
        assertEquals(setOf(b at 0, a at 10), frame())
        session.selection.moveTo(0, 5_000)
        assertEquals("its parts are not drawn", setOf(b at 0, a at 10), frame())
        draw(checkNotNull(scene.parts))
        assertEquals(setOf(copyOfA() at 0, b at 0), frame())
        session.selection.finishMove()
        assertEquals(setOf(copyOfA() at 0, b at 0), frame())
        assertEquals(setOf(copyOfA() at 0, selected() at 0), frame(drawn = true))
    }

    @Test
    fun `dropping the selection just after a move changes nothing on screen`() {
        moveA()
        session.selection.clear()
        assertEquals(setOf(b at 0, a at 10), frame())
        assertEquals(setOf(b at 0, copyOfA() at 0), frame(drawn = true))
    }

    @Test
    fun `a stroke written just after a move shows at once, and the move once`() {
        moveA()
        val target = checkNotNull(session.ink.target(page))
        val wet = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(120))
        val id = checkNotNull(wet).stroke.id
        assertEquals("still wet", setOf(b at 0, a at 10), frame())
        session.ink.dry(setOf(id))
        assertEquals(setOf(b at 0, a at 10, id at 0), frame())
        assertEquals(setOf(b at 0, copyOfA() at 0, id at 0), frame(drawn = true))
    }

    @Test
    fun `an edit on other strokes during a move does not interrupt it`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()
        val c = write(at = 120)
        session.selection.moveTo(20_000, 0)
        assertEquals("the new parts are not drawn", setOf(b at 0, a at 20, c at 0), frame())
        assertEquals(setOf(b at 0, a at 20, c at 0), frame(drawn = true))
    }

    @Test
    fun `the same selection can be dragged again and again`() {
        moveA()
        for (cm in 2..4) {
            // Late for the second drag, ready for the third.
            if (cm == 3) frame(drawn = true)
            session.selection.moveTo(5_000, 0)
            assertEquals(setOf(b at 0, a at cm * 10 - 5), frame())
            session.selection.moveTo(10_000, 0)
            assertEquals(setOf(b at 0, a at cm * 10), frame())
            session.selection.finishMove()
            assertEquals(setOf(b at 0, a at cm * 10), frame())
        }
        assertEquals(setOf(b at 0, selected() at 0), frame(drawn = true))
    }

    @Test
    fun `the strokes are held where they were dropped, even without a frame there`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()
        session.selection.moveTo(30_000, 0)
        session.selection.finishMove()
        assertEquals(setOf(b at 0, a at 30), frame())
    }

    @Test
    fun `so are they when another edit came during the move`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()
        val c = write(at = 120)
        frame()
        session.selection.moveTo(30_000, 0)
        session.selection.finishMove()
        assertEquals(setOf(b at 0, a at 30, c at 0), frame())
        session.selection.moveTo(5_000, 0)
        val d = write(at = 140)
        assertEquals("before its parts", setOf(b, a, c, d), frame().map { it.id }.toSet())
    }

    @Test
    fun `a late drawing does not erase a stroke from what is held`() {
        frame(drawn = true)
        val pictures = listOf(scene.page.preview, scene.page.tiles.tile(0, 0))
        val requests = pictures.map { it.request(ink) }
        requests.forEach { it.begin() }
        val c = write(at = 120)
        scene.follow(ink)
        pictures.forEach { it.follow(ink) }
        assertEquals(setOf(a at 0, b at 0, c at 0), frame())

        select(a)
        session.selection.moveTo(10_000, 0)
        session.selection.finishMove()
        frame()
        for (request in requests) request.picture.deliver(request, setOf(a, b))
        assertEquals(setOf(a at 0, b at 0, c at 0), frame())
    }

    @Test
    fun `a stroke written after a very large move shows at once`() {
        val many = List(150) { write(at = 5 + it) }
        frame(drawn = true)
        session.selection.select(page, ink.strokes.filter { it.stroke.id in many })
        session.selection.moveTo(10_000, 0)
        session.selection.finishMove()
        frame()
        val c = write(at = 120)
        assertEquals((many + a + b + c).map { it at 0 }.toSet(), frame())
    }

    @Test
    fun `a stroke deleted then restored just after a move shows once`() {
        moveA()
        assertTrue(session.ink.delete(page.id, ink.strokes.filter { it.stroke.id == b }))
        assertEquals("the page is late", setOf(b at 0, a at 10), frame())
        runBlocking { session.history.undo { session.ink.apply(it as InkEdit) } }
        assertEquals(setOf(b at 0, a at 10), frame())
    }

    @Test
    fun `an undo just after a move stays atomic`() {
        moveA()
        runBlocking { session.history.undo { session.ink.apply(it as InkEdit) } }
        assertEquals(setOf(b at 0, a at 10), frame())
        assertEquals(setOf(b at 0, a at 0), frame(drawn = true))
    }

    @Test
    fun `an interrupted move is taken back at once`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()
        session.selection.cancelMove()
        assertEquals(setOf(a at 0, b at 0), frame())
    }

    @Test
    fun `a zoom keeps what is on screen until the page is drawn`() {
        moveA()
        scene.changeZoom(1.5f)
        assertEquals(setOf(b at 0, a at 10), frame())
        assertEquals(setOf(b at 0, copyOfA() at 0), frame(drawn = true))
    }

    @Test
    fun `more changes than a page remembers are still shown in one frame`() {
        val many = List(150) { write(at = 5 + it) }
        frame(drawn = true)
        session.selection.select(page, ink.strokes.filter { it.stroke.id in many })
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        session.selection.finishMove()
        val before = many.map { it at 0 }.toSet() + setOf(a at 0, b at 0)
        assertEquals("the move was never on screen", before, frame())
        val copies = ink.strokes.filter { it.isShown }.map { it.stroke.id at 0 }.toSet()
        assertEquals(152, copies.size)
        assertEquals(copies, frame(drawn = true))
    }

    @Test
    fun `a page that left the screen holds nothing`() {
        moveA()
        scene.leave()
        assertEquals(setOf(b at 0, copyOfA() at 0), frame(drawn = true))
    }

    @Test
    fun `a theme change during a move does not interrupt it`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()

        changeTheme()
        assertEquals("nothing of the old theme", emptySet<Shown>(), frame())
        assertEquals(setOf(b at 0, a at 10), frame(drawn = true))
        session.selection.moveTo(20_000, 0)
        assertEquals(setOf(b at 0, a at 20), frame())
        session.selection.finishMove()
        assertEquals(setOf(b at 0, a at 20), frame())
        assertEquals(setOf(b at 0, selected() at 0), frame(drawn = true))
    }

    @Test
    fun `a theme change during a turn keeps the turn`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.turnBy(90.0)
        frame()

        changeTheme()
        frame()
        frame(drawn = true)
        val change = lastView.layers.last().change
        assertEquals(60.0, change.mapY(60.0, 40.0), 1e-6)
        assertNull("of the old theme", lastView.layers.last().livePicture)
        session.selection.finishMove()
        assertEquals(setOf(b at 0, selected() at 0), frame(drawn = true))
    }

    @Test
    fun `a theme change while a move is held shows the page once drawn`() {
        moveA()
        changeTheme()

        assertEquals("nothing of the old theme", emptySet<Shown>(), frame())
        assertEquals(setOf(b at 0, selected() at 0), frame(drawn = true))
        assertNotNull("still selected", mark())
        session.selection.moveTo(5_000, 0)
        assertEquals(setOf(b at 0, a at 15), frame())
    }

    /** As [DryLayer.setTheme] does: everything is drawn again. */
    private fun changeTheme() {
        scene = PageScene(area, ink, 1f)
    }

    @Test
    fun `the mark is on the strokes, or nowhere`() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        assertEquals(0f, mark()?.xMm)
        session.selection.moveTo(10_000, 0)
        assertEquals(10f, mark()?.xMm)
        session.selection.finishMove()
        assertEquals(10f, mark()?.xMm)
        select(b)
        assertNull("the page is not drawn yet", mark())
        frame(drawn = true)
        assertNotNull(mark())
    }

    private fun mark(): SceneLayer<Set<UUID>>? {
        frame()
        return scene.marked(lastView, session.selection.selected)
    }

    private lateinit var lastView: SceneView<Set<UUID>>

    /** Moves [a] by 10 mm. The page does not show it yet, only the parts do. */
    private fun moveA() {
        frame(drawn = true)
        select(a)
        frame(drawn = true)
        session.selection.moveTo(10_000, 0)
        frame()
        session.selection.finishMove()
        assertEquals(setOf(b at 0, a at 10), frame())
    }

    private data class Shown(val id: UUID, val xMm: Int)

    private infix fun UUID.at(xMm: Int) = Shown(this, xMm)

    /**
     * What is on screen, each stroke exactly once.
     *
     * @param drawn whether the workers finish everything before
     */
    private fun frame(drawn: Boolean = false): Set<Shown> {
        val selected = session.selection.selected
        scene.follow(ink)
        scene.select(selected)
        val parts = scene.parts
        if (drawn) {
            draw(scene.page)
            parts?.let(::draw)
        }
        val arePartsReady = parts != null && isDrawn(parts.base) && isDrawn(parts.strokes)
        lastView = scene.update(selected, isDrawn(scene.page), arePartsReady)
        val shown =
            lastView.layers.flatMap { layer ->
                val image = layer.tiles.tile(0, 0).image ?: layer.ink.preview.image.orEmpty()
                val missing = layer.tiles.tile(0, 0).missing.map { it.stroke.id }
                (image + missing).map { it at layer.xMm.toInt() }
            } + scene.strokesOver(lastView).map { it.stroke.id at 0 }
        assertEquals("shown twice", shown.distinctBy { it.id }.size, shown.size)
        return shown.toSet()
    }

    private fun draw(parts: SelectionParts<Set<UUID>>) {
        draw(parts.base)
        draw(parts.strokes)
    }

    private fun draw(pictures: InkPictures<Set<UUID>>) {
        val image = pictures.latestInk.strokes.filter { it.isShown }.map { it.stroke.id }.toSet()
        for (picture in listOf(pictures.preview, pictures.tiles.tile(0, 0))) {
            assertTrue(picture.deliver(picture.request(pictures.latestInk), image))
        }
    }

    private fun isDrawn(pictures: InkPictures<Set<UUID>>) =
        pictures.preview.isDrawn && pictures.tile(0, 0).isDrawn

    private fun select(id: UUID) =
        session.selection.select(page, ink.strokes.filter { it.stroke.id == id })

    private fun selected() = checkNotNull(session.selection.selected).strokes.single().stroke.id

    private fun copyOfA() =
        ink.strokes
            .single {
                it.stroke.deletedAt == null && it.stroke.points == line(40).movedBy(10_000, 0)
            }
            .stroke
            .id

    private fun write(at: Int): UUID {
        val target = checkNotNull(session.ink.target(page))
        val stroke = session.ink.addWetStroke(target, StrokeTool.PEN, 0, 500, null, line(at))
        return checkNotNull(stroke).stroke.id.also { session.ink.dry(setOf(it)) }
    }

    private fun line(at: Int) =
        StrokePoints(
            intArrayOf(20_000, 60_000),
            intArrayOf(at * 1_000, at * 1_000),
            intArrayOf(0, 8),
        )
}
