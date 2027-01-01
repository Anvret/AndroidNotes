package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageInkTest {
    private val everywhere = MmBox(0f, 0f, 210f, 297f)
    private val topLeft = MmBox(0f, 0f, 50f, 50f)
    private val bottomRight = MmBox(150f, 200f, 200f, 250f)

    @Test
    fun `strokes are in drawing order, a late highlighter included`() {
        val pen = strokeAt(1, 10)
        val highlighter = strokeAt(2, 10, StrokeTool.HIGHLIGHTER)
        val laterPen = strokeAt(3, 10)
        val ink = pageInk(pen).with(added(laterPen)).with(added(highlighter))

        assertEquals(listOf(highlighter, pen, laterPen), ink.strokes.map { it.stroke })
    }

    @Test
    fun `a new stroke goes above all the others, even deleted`() {
        assertEquals("a0", pageInk().nextOrderKey().value)
        val deleted = strokeAt(7, 10).withDeletedAt(5, 5)
        val ink = pageInk(strokeAt(1, 10), deleted, strokeAt(3, 10, StrokeTool.HIGHLIGHTER))
        assertTrue(ink.nextOrderKey() > deleted.orderKey)
    }

    @Test
    fun `quick strokes get growing keys`() {
        var ink = pageInk()
        val keys =
            List(200) {
                val key = ink.nextOrderKey()
                ink = ink.with(added(strokeAt(1, 10).copy(id = UUID.randomUUID(), orderKey = key)))
                key
            }
        assertEquals(keys.sorted().distinct(), keys)
        assertEquals(keys, ink.strokes.map { it.stroke.orderKey })
    }

    @Test
    fun `an edit applied twice changes nothing`() {
        val drawn = strokeAt(1, 10)
        val deletion = deleted(drawn, 2_000)
        val once = pageInk().with(added(drawn)).with(deletion)
        val twice = once.with(added(drawn)).with(deletion)

        assertEquals(once.strokes.map { it.stroke }, twice.strokes.map { it.stroke })
        assertEquals(once.version, twice.version)
    }

    @Test
    fun `only the strokes that touch a part change it`() {
        val before = pageInk()
        val after = before.with(added(strokeAt(1, 10)))

        assertEquals(1, after.changesSince(before.version, topLeft)?.added?.size)
        assertTrue(after.changesSince(before.version, bottomRight)!!.isEmpty)
        assertTrue(after.changesSince(after.version, topLeft)!!.isEmpty)
    }

    @Test
    fun `a deleted then a restored stroke are seen`() {
        val drawn = strokeAt(1, 10)
        val before = pageInk(drawn)
        val without = before.with(deleted(drawn, 2_000))
        val again = without.with(restored(drawn, 3_000))

        assertTrue(without.changesSince(before.version, topLeft)!!.hasRemoved)
        val back = again.changesSince(without.version, topLeft)!!
        assertEquals(listOf(drawn.id), back.added.map { it.stroke.id })
        assertFalse(back.hasRemoved)
        assertTrue("as it was", again.changesSince(before.version, topLeft)!!.isEmpty)
        assertSame(
            "the outline is not computed again",
            before.strokes[0].shape,
            back.added[0].shape,
        )
    }

    @Test
    fun `a wet stroke only shows once dry`() {
        val drawn = strokeAt(1, 10)
        val before = pageInk()
        val wet = before.with(added(drawn), wetIds = setOf(drawn.id))
        assertEquals(1, wet.strokes.size)
        assertEquals("nothing to draw", before.version, wet.version)

        val dry = wet.dried(setOf(drawn.id))
        assertEquals(1, dry.changesSince(before.version, everywhere)?.added?.size)
    }

    @Test
    fun `a stroke deleted while wet never shows`() {
        val drawn = strokeAt(1, 10)
        val before = pageInk()
        val ink =
            before
                .with(added(drawn), wetIds = setOf(drawn.id))
                .with(deleted(drawn, 2_000))
                .dried(setOf(drawn.id))

        assertEquals(before.version, ink.version)
        assertFalse(ink.strokes.single().isShown)
    }

    @Test
    fun `missing strokes are given in drawing order`() {
        val before = pageInk()
        val after =
            before.with(added(strokeAt(1, 10))).with(added(strokeAt(2, 10, StrokeTool.HIGHLIGHTER)))
        assertEquals(
            listOf(StrokeTool.HIGHLIGHTER, StrokeTool.PEN),
            after.changesSince(before.version, topLeft)!!.added.map { it.stroke.tool },
        )
    }

    @Test
    fun `changes that are too old are forgotten, never wrong`() {
        val drawn = strokeAt(1, 10)
        var ink = pageInk(drawn)
        for (i in 1..300) {
            val time = 2_000L + i
            ink = ink.with(if (i % 2 == 1) deleted(drawn, time) else restored(drawn, time))
        }
        assertNull(ink.changesSince(0, topLeft))
        assertNull(ink.changesSince(43, topLeft))
        assertTrue(ink.changesSince(44, topLeft)!!.isEmpty)
        assertEquals(1, ink.changesSince(45, topLeft)!!.added.size)
    }

    @Test
    fun `the bounds contain the width of the stroke`() {
        val bounds = PageStroke(strokeAt(1, 10).copy(width = 5_000), isWet = false).shape.bounds
        assertTrue(bounds.left < 7.5f && bounds.right > 12.5f)
        val empty = strokeAt(1, 10).copy(points = pointsAt())
        assertFalse(PageStroke(empty, isWet = false).shape.bounds.intersects(everywhere))
    }

    // Merge of another copy.

    @Test
    fun `a merge adds the images of the other copy, without another version`() {
        val mine = image(0)
        val theirs = image(1)
        val ink = PageInk(PageStrokes(listOf(strokeAt(1, 10)), images = listOf(mine)))

        val merged = ink.mergedWith(PageStrokes(emptyList(), images = listOf(theirs)))

        assertEquals(listOf(mine, theirs), merged.images)
        assertEquals(ink.strokes, merged.strokes)
        assertEquals("images are not in the pictures", ink.version, merged.version)
        assertSame(ink.origin, merged.origin)
    }

    @Test
    fun `the newest state of an image wins, whatever changed in it`() {
        val old = image(0)
        val ink = PageInk(PageStrokes(emptyList(), images = listOf(old)))
        val changes =
            listOf(
                old.copy(updatedAt = 2_000, centerX = 120_000, centerY = 90_000),
                old.copy(updatedAt = 2_000, width = 40_000, height = 30_000),
                old.copy(updatedAt = 2_000, crop = ImageCrop(0.1f, 0.2f, 0.8f, 0.9f)),
                old.copy(updatedAt = 2_000, isLocked = true),
                old.copy(updatedAt = 2_000, rotation = 1.5f),
                old.copy(updatedAt = 2_000, deletedAt = 2_000),
            )
        for (newer in changes) {
            assertEquals(
                listOf(newer),
                ink.mergedWith(PageStrokes(emptyList(), images = listOf(newer))).images,
            )
            val here = PageInk(PageStrokes(emptyList(), images = listOf(newer)))
            assertSame(
                "an older copy changes nothing",
                here,
                here.mergedWith(PageStrokes(emptyList(), images = listOf(old))),
            )
        }
    }

    @Test
    fun `an image deleted here comes back only if it changed there after`() {
        val deleted = image(0).copy(updatedAt = 3_000, deletedAt = 3_000)
        val ink = PageInk(PageStrokes(emptyList(), images = listOf(deleted)))
        val movedBefore = image(0).copy(updatedAt = 2_000, centerX = 1)
        val movedAfter = image(0).copy(updatedAt = 4_000, centerX = 1)

        assertSame(ink, ink.mergedWith(PageStrokes(emptyList(), images = listOf(movedBefore))))
        assertEquals(
            listOf(movedAfter),
            ink.mergedWith(PageStrokes(emptyList(), images = listOf(movedAfter))).images,
        )
    }

    @Test
    fun `a merge of strokes keeps the images of the page, those that the copy lacks included`() {
        val image = image(0)
        val ink = PageInk(PageStrokes(listOf(strokeAt(1, 10)), images = listOf(image)))
        val added = ink.mergedWith(PageStrokes(listOf(strokeAt(1, 10), strokeAt(2, 20))))
        assertEquals(listOf(image), added.images)

        val longer = stroke(1, StrokeTool.PEN, pointsAt(10, 20, 30))
        val replaced = ink.mergedWith(PageStrokes(listOf(longer)))
        assertEquals("other ink with the same ID", listOf(image), replaced.images)
        assertEquals(listOf(longer), replaced.strokes.map { it.stroke })
    }

    @Test
    fun `a copy with nothing new gives the same page, images included`() {
        val ink = PageInk(PageStrokes(listOf(strokeAt(1, 10)), images = listOf(image(0))))
        assertSame(
            ink,
            ink.mergedWith(PageStrokes(listOf(strokeAt(1, 10)), images = listOf(image(0)))),
        )
        assertSame(ink, ink.mergedWith(PageStrokes(emptyList())))
    }

    private fun pageInk(vararg strokes: Stroke) = PageInk(PageStrokes(strokes.toList()))

    private fun added(stroke: Stroke) = StrokeEdit(added = listOf(stroke))

    private fun deleted(stroke: Stroke, now: Long) =
        StrokeEdit(deletionChanges = listOf(DeletionChange(stroke.id, now, now)))

    private fun restored(stroke: Stroke, now: Long) =
        StrokeEdit(deletionChanges = listOf(DeletionChange(stroke.id, null, now)))
}

/** The [number]th stroke, a dot at [mm] from both edges of its page. */
internal fun strokeAt(number: Int, mm: Int, tool: StrokeTool = StrokeTool.PEN): Stroke =
    stroke(number, tool, pointsAt(mm))

private fun pointsAt(vararg mm: Int) =
    StrokePoints(
        IntArray(mm.size) { mm[it] * 1_000 },
        IntArray(mm.size) { mm[it] * 1_000 },
        IntArray(mm.size) { it },
    )
