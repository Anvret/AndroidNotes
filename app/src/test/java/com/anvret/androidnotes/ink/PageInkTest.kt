package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.strokes.stroke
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
