package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeWriterTest {
    private val storage = FakeStrokeRepository(emptySet())
    private val page = testPages(1)[0]
    private val ink = testSession(storage).ink.apply { keepLoaded(listOf(page)) }

    /** What the wet layer was told, with the number of strokes saved at that time. */
    private val calls = mutableListOf<String>()
    private val wetLayer =
        object : WetLayer<Int> {
            override fun finish(key: Int) {
                calls += "finish $key, saved ${saved()}"
            }

            override fun cancel(key: Int) {
                calls += "cancel $key, saved ${saved()}"
            }
        }
    private val writer = StrokeWriter(ink, wetLayer)

    @Test
    fun `a stroke is saved before the wet layer hears that it is finished`() {
        start(1)
        assertNotNull(writer.finish(POINTS, 1_000))
        assertEquals(listOf("finish 1, saved 1"), calls)
        assertNull(writer.writingKey)
        assertEquals(0, shown())

        writer.handOver(setOf(1), 1_100)
        assertEquals(1, shown())
    }

    @Test
    fun `a stroke is saved with the opacity it was started with`() {
        val target = checkNotNull(ink.target(page))
        writer.start(1, 0, target, StrokeTool.HIGHLIGHTER, 0, 500, opacity = 90)
        val stroke = checkNotNull(writer.finish(POINTS, 1_000)).stroke
        assertEquals(90, stroke.opacity)
        assertEquals(listOf(stroke), storage.strokes[page.id])

        start(2)
        assertNull("the pen has none", checkNotNull(writer.finish(POINTS, 2_000)).stroke.opacity)
    }

    @Test
    fun `a cancelled stroke is not saved, and only once`() {
        start(1)
        repeat(2) { writer.cancel(1_000) }
        assertEquals(listOf("cancel 1, saved 0"), calls)
    }

    @Test
    fun `the pen writes although the palm is there, and one pen at a time`() {
        assertFalse("the palm", writer.canStart(isStylus = false, isIgnored = false))
        assertFalse("on the toolbar", writer.canStart(isStylus = true, isIgnored = true))
        assertTrue(writer.canStart(isStylus = true, isIgnored = false))
        start(1, pointerId = 3)
        assertEquals("the palm lifted is another pointer", 3, writer.writingPointerId)
        assertFalse(writer.canStart(isStylus = true, isIgnored = false))
    }

    @Test
    fun `losing the wet layer with the pen down drops only that stroke, without a word to it`() {
        start(1)
        writer.finish(POINTS, 1_000)
        start(2)
        calls.clear()

        writer.onWetLayerGone()

        assertTrue(calls.isEmpty())
        assertNull(writer.writingKey)
        assertEquals(1, saved())
        assertEquals(1, shown())
        assertFalse(writer.holdsPages(1_001))
        // The end of the lost stroke.
        writer.cancel(1_100)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `a stroke cut short by leaving is saved once, and dry when the view comes back`() {
        val scribbles = mutableListOf<PageStroke>()
        val writer = StrokeWriter(ink, wetLayer) { _, stroke -> scribbles += stroke }
        writer.landPen(pointerId = 0)
        writer.start(1, 0, checkNotNull(ink.target(page)), StrokeTool.PEN, 0, 500, null)
        writer.finish(POINTS, 1_000, canBeScribble = false)
        assertTrue("never erases", scribbles.isEmpty())

        // The view goes away before the hand-over, and its touch is cancelled.
        writer.cancel(1_001)
        writer.onWetLayerGone()
        writer.handOver(setOf(1), 1_002)

        assertEquals(1, saved())
        assertEquals(1, ink.pageInk(page.id)?.strokes?.size)
        assertEquals(1, shown())
    }

    @Test
    fun `a pen that draws nothing holds the pages until it is lifted`() {
        assertFalse("no pen", writer.isPenDown || writer.holdsPages(1_000))
        writer.landPen(pointerId = 3)
        assertTrue(writer.isPenDown && writer.holdsPages(1_000))
        writer.liftPen(pointerId = 0)
        assertTrue("only the palm was lifted", writer.isPenDown)
        writer.liftPen(pointerId = 3)
        assertFalse(writer.isPenDown || writer.holdsPages(1_000))

        writer.landPen(pointerId = 3)
        writer.liftPen()
        assertFalse("the touch was cancelled", writer.isPenDown)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `a pen whose stroke is dropped still holds the pages`() {
        writer.landPen(pointerId = 0)
        start(1)
        writer.cancel(1_000)
        assertNull(writer.writingKey)
        assertTrue(writer.isPenDown && writer.holdsPages(9_000))

        writer.liftPen(pointerId = 0)
        assertFalse(writer.isPenDown || writer.holdsPages(9_000))
    }

    @Test
    fun `the pages wait for the hand-over, but not for ever`() {
        start(1)
        assertTrue(writer.holdsPages(9_000))
        writer.finish(POINTS, 10_000)
        assertTrue(writer.holdsPages(10_999))
        assertFalse(writer.holdsPages(11_000))
        writer.handOver(setOf(1), 10_020)
        assertFalse(writer.holdsPages(10_021))
    }

    @Test
    fun `the hand-over is overdue only with the pen up`() {
        assertFalse(writer.isStuck(50_000))
        start(1)
        writer.finish(POINTS, 10_000)
        assertFalse(writer.isStuck(10_999))
        assertTrue(writer.isStuck(11_000))

        start(2)
        assertFalse("ink waits for this stroke", writer.isStuck(20_000))
        writer.finish(POINTS, 20_000)
        assertFalse(writer.isStuck(20_500))
        assertTrue(writer.isStuck(21_000))
        writer.handOver(setOf(1, 2), 21_000)
        assertFalse(writer.isStuck(30_000))
    }

    @Test
    fun `the wet layer is replaced only if it had something to do`() {
        assertFalse("never used", writer.needsNewWetLayer(500))
        start(1)
        assertTrue("pen down", writer.needsNewWetLayer(500))
        writer.finish(POINTS, 10_000)
        assertTrue("waiting", writer.needsNewWetLayer(15_000))
        writer.handOver(setOf(1), 15_000)
        assertTrue("its pause after a hand-over", writer.needsNewWetLayer(15_999))
        assertFalse(writer.needsNewWetLayer(16_000))
        start(2)
        writer.finish(POINTS, 20_000)
        writer.onWetLayerGone()
        assertFalse("already new", writer.needsNewWetLayer(20_001))
    }

    @Test
    fun `a stroke whose page turns out to be read-only is taken off the screen`() {
        ink.keepLoaded(emptyList())
        storage.readOnlyPages[page.id] = ReadOnlyReason.UNREADABLE
        val gate = CompletableDeferred<Unit>().also { storage.loadGate = it }
        ink.keepLoaded(listOf(page))
        start(1)
        gate.complete(Unit)

        assertNull(writer.finish(POINTS, 1_000))
        assertEquals(listOf("cancel 1, saved 0"), calls)
        assertNull(writer.writingKey)
    }

    private fun start(key: Int, pointerId: Int = 0) =
        writer.start(key, pointerId, checkNotNull(ink.target(page)), StrokeTool.PEN, 0, 500, null)

    private fun saved() = storage.strokes[page.id].orEmpty().size

    private fun shown() = ink.pageInk(page.id)?.strokes.orEmpty().count { it.isShown }

    private companion object {
        val POINTS = StrokePoints(intArrayOf(1), intArrayOf(2), intArrayOf(0))
    }
}
