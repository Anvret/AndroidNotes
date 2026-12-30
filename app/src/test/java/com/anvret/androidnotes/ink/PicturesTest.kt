package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strings take the place of the bitmaps. */
class PicturesTest {
    private val picture = Picture<String>(MmBox(0f, 0f, 50f, 50f))
    private val blank = PageInk(PageStrokes(emptyList()))
    private val near = strokeAt(1, 10)
    private val far = strokeAt(2, 100)

    @Test
    fun `a new stroke is drawn over the picture until it is drawn again`() {
        draw(blank)
        val ink = blank.with(added(near))
        picture.follow(ink)
        assertEquals(listOf(near), picture.missing.map { it.stroke })
        assertFalse(picture.isWrong)

        draw(ink)
        picture.follow(ink)
        assertTrue(picture.missing.isEmpty())
    }

    @Test
    fun `a stroke elsewhere does not touch the picture`() {
        draw(blank)
        picture.follow(blank.with(added(far)))
        assertTrue(picture.missing.isEmpty())
        assertFalse(picture.isWrong)
        assertEquals("image", picture.image)
    }

    @Test
    fun `a deleted stroke makes the picture wrong, and its return right again`() {
        val ink = blank.with(added(near))
        draw(ink)
        val without = ink.with(deletion(near, 2_000, 2_000))
        picture.follow(without)
        assertTrue(picture.isWrong)
        assertEquals("shown until the next one", "image", picture.image)

        picture.follow(without.with(deletion(near, null, 3_000)))
        assertFalse(picture.isWrong)
        assertTrue(picture.missing.isEmpty())
    }

    @Test
    fun `a request that waits for a worker follows the ink, not one being drawn`() {
        val ink = blank.with(added(near))
        val first = ink.with(deletion(near, 2_000, 2_000))
        val request = picture.request(ink)
        picture.updateRequest(first)
        request.begin()
        assertEquals(first, request.ink)
        val second = first.with(deletion(near, null, 3_000))
        picture.updateRequest(second)
        assertEquals(first, request.ink)

        // Shown although it is already old: changes that never stop must not starve it.
        assertTrue(picture.deliver(request, "image"))
        picture.follow(second)
        assertEquals(listOf(near.id), picture.missing.map { it.stroke.id })
    }

    @Test
    fun `a stroke added while the picture is being drawn is missing from it`() {
        val request = picture.request(blank)
        val ink = blank.with(added(near))
        picture.follow(ink)
        assertTrue(picture.deliver(request, "old"))
        picture.follow(ink)
        assertEquals(1, picture.missing.size)
    }

    @Test
    fun `a canceled or replaced drawing is not taken`() {
        val first = picture.request(blank)
        val second = picture.request(blank)
        assertTrue(first.isCanceled)
        assertFalse(picture.deliver(first, "first"))
        assertFalse(picture.isDrawn)
        assertTrue(picture.deliver(second, null))
        assertTrue("without ink it is drawn too", picture.isDrawn)

        val late = picture.request(blank)
        picture.forget()
        assertFalse(picture.deliver(late, "late"))
        assertNull(picture.image)
    }

    @Test
    fun `before the first drawing, the strokes since the page was loaded are missing`() {
        val loaded = PageInk(PageStrokes(listOf(near)))
        val new = strokeAt(3, 20)
        val request = picture.request(loaded)
        picture.follow(loaded.with(added(new)))
        assertEquals(listOf(new), picture.missing.map { it.stroke })

        picture.deliver(request, "image")
        picture.follow(loaded.with(added(new)))
        assertEquals(listOf(new), picture.missing.map { it.stroke })

        picture.forget()
        picture.follow(loaded.with(added(new)))
        assertEquals(listOf(new), picture.missing.map { it.stroke })
    }

    @Test
    fun `a stroke over several tiles counts once and is never cut`() {
        val tiles = List(3) { MmBox(it * 50f, 0f, (it + 1) * 50f, 300f) }
        val direct = DirectStrokes(max = 64)
        val strokes = List(40) { PageStroke(wideStroke(), isWet = false) }
        val drawn = tiles.map { tile -> drawn(direct, strokes, tile) }
        assertEquals(List(3) { strokes.map { it.shape } }, drawn)
    }

    @Test
    fun `a crowd is limited to the topmost strokes, the same in every tile`() {
        val direct = DirectStrokes(max = 2)
        val strokes = List(5) { PageStroke(wideStroke(), isWet = false) }
        val top = strokes.takeLast(2).map { it.shape }
        assertEquals(top, drawn(direct, strokes, picture.area))
        assertEquals(top, drawn(direct, strokes, MmBox(50f, 0f, 100f, 300f)))

        direct.startFrame()
        assertEquals(1, drawn(direct, strokes.take(1), picture.area).size)
    }

    @Test
    fun `the few strokes missing from a preview show even in a full frame`() {
        val direct = DirectStrokes(max = 1)
        val first = List(3) { PageStroke(near, isWet = false) }
        val second = List(3) { PageStroke(near, isWet = false) }
        assertEquals(3, drawn(direct, first, picture.area, isLimited = false).size)
        assertEquals(3, drawn(direct, second, picture.area, isLimited = false).size)
        val elsewhere = PageStroke(far, isWet = false)
        assertTrue(drawn(direct, listOf(elsewhere), picture.area, isLimited = false).isEmpty())
    }

    @Test
    fun `tiles cover the page and nothing more`() {
        val tiles = PageTiles<String>(PageSize(210f, 297f), 10f)
        assertEquals(5, tiles.columns)
        assertEquals(6, tiles.rows)
        assertEquals(2_100 - 4 * TILE_PX, tiles.tileWidth(4))
        assertEquals(TILE_PX, tiles.tileHeight(0))
        assertEquals(MmBox(204.8f, 256f, 210f, 297f), tiles.tile(4, 5).area)
        assertTrue("kept", tiles.tile(1, 1) === tiles.tile(1, 1))
    }

    @Test
    fun `tiles can start outside the page`() {
        val tiles = PageTiles<String>(MmBox(-20f, 10f, 80f, 20f), 10f)
        assertEquals(2, tiles.columns)
        assertEquals(1, tiles.rows)
        assertEquals(MmBox(31.2f, 10f, 80f, 20f), tiles.tile(1, 0).area)
    }

    @Test
    fun `tiles are ready once all those on screen are exact`() {
        val tiles = PageTiles<String>(PageSize(210f, 297f), 10f)
        val preview = Picture<String>(PageSize(210f, 297f).toBox())
        assertFalse(tiles.isReady(0..1, 0..0))
        tiles.tile(0, 0).adopt("a")
        assertFalse(tiles.isReady(0..1, 0..0, preview))
        preview.adopt("whole page")
        assertTrue("shown by the preview", tiles.isReady(0..1, 0..0, preview))
        assertFalse(tiles.isReady(0..1, 0..0))
        tiles.tile(1, 0).adopt(null)
        assertTrue(tiles.isReady(0..1, 0..0))

        val ink = PageInk(PageStrokes(emptyList()))
        tiles.tile(0, 0).follow(ink.with(StrokeEdit(added = listOf(near))))
        assertFalse("it misses a stroke", tiles.isReady(0..1, 0..0, preview))
    }

    @Test
    fun `the lifted strokes are shown from the first move until the page shows it`() {
        val switch = LiftSwitch()
        switch.update(isMoving = false, isPageReady = true, areThePartsReady = true)
        assertFalse(switch.isActive || switch.isLifted)

        switch.update(isMoving = true, isPageReady = true, areThePartsReady = false)
        assertTrue("they wait", switch.isActive && !switch.isLifted)
        switch.update(isMoving = true, isPageReady = true, areThePartsReady = true)
        assertTrue(switch.isLifted)
        switch.update(isMoving = true, isPageReady = true, areThePartsReady = false)
        assertTrue("a tile that comes on screen is late", switch.isLifted)

        // The stylus is up: the tiles of the page are old.
        switch.update(isMoving = false, isPageReady = false, areThePartsReady = false)
        assertTrue(switch.isLifted)
        switch.update(isMoving = false, isPageReady = true, areThePartsReady = true)
        assertFalse(switch.isActive || switch.isLifted)
    }

    @Test
    fun `parts that change during a move wait for their pictures`() {
        val old = LiftSwitch().apply { update(true, isPageReady = true, areThePartsReady = true) }
        val new = LiftSwitch().apply { follow(old) }
        assertTrue(new.isActive && !new.isLifted)
    }

    @Test
    fun `the tiles on screen are found from the place of the page`() {
        assertEquals(0, firstTile(0f))
        assertEquals(1, firstTile(-600f))
        assertEquals(-1, firstTile(100f))
        assertEquals(3, lastTile(-600f, 1_000))
        assertTrue("page below the screen", lastTile(1_100f, 1_000) < 0)
    }

    @Test
    fun `the oldest images are forgotten first, never those of this frame`() {
        val pictures =
            List(6) { index ->
                Picture<String>(picture.area).apply {
                    deliver(request(blank), if (index == 0) null else "image")
                    lastFrame = index
                }
            }
        trimPictures(pictures, maxImages = 3, frame = 5)
        assertEquals(listOf(3, 4, 5), pictures.filter { it.image != null }.map { it.lastFrame })
        assertTrue("no image to give back", pictures[0].isDrawn)

        for (picture in pictures) picture.lastFrame = 6
        trimPictures(pictures, maxImages = 1, frame = 6)
        assertEquals(3, pictures.count { it.image != null })
    }

    private fun drawn(
        direct: DirectStrokes,
        strokes: List<PageStroke>,
        area: MmBox,
        isLimited: Boolean = true,
    ) = buildList { direct.draw(strokes, area, isLimited) { add(it) } }

    /** Crosses the three tiles of the test. */
    private fun wideStroke() =
        near.copy(
            points = StrokePoints(intArrayOf(5_000, 145_000), intArrayOf(9, 9), intArrayOf(0, 1)),
        )

    private fun draw(ink: PageInk) = picture.deliver(picture.request(ink), "image")

    private fun added(stroke: Stroke) = StrokeEdit(added = listOf(stroke))

    private fun deletion(stroke: Stroke, deletedAt: Long?, now: Long) =
        StrokeEdit(deletionChanges = listOf(DeletionChange(stroke.id, deletedAt, now)))
}
