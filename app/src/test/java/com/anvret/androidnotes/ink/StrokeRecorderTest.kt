package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokePoints
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeRecorderTest {
    /** At 10 px per mm, with the page at (100, 50). */
    private val recorder =
        StrokeRecorder(initialCapacity = 2).apply { start(100f, 50f, 10.0, 5_000) }

    @Test
    fun `points are in micrometers from the corner of the page`() {
        add(100f, 50f, 5_000)
        add(110.5f, 60f, 5_004)
        // Outside the page: wet ink may cross its edge.
        add(90f, 40f, 5_008)

        val points = recorder.toPoints()
        assertEquals(listOf(0, 1_050, -1_000), List(3) { points.x(it) })
        assertEquals(listOf(0, 1_000, -1_000), List(3) { points.y(it) })
        assertEquals(listOf(0, 4, 8), List(3) { points.t(it) })
    }

    @Test
    fun `what ink refuses is dropped`() {
        assertTrue(add(110f, 60f, 5_000))
        assertFalse("same place and time", add(110f, 60f, 5_000))
        assertFalse("same micrometer", add(110.001f, 60f, 5_000))
        assertFalse(add(Float.NaN, 60f, 5_001))
        assertTrue("the pen rests", add(110f, 60f, 5_004))
        assertTrue("another place at the same time", add(111f, 60f, 5_004))
        assertEquals(3, recorder.size)
    }

    @Test
    fun `time never goes back`() {
        add(110f, 60f, 5_010)
        assertTrue(add(120f, 60f, 5_004))
        assertEquals(10, recorder.t(1))
        assertFalse(add(120f, 60f, 5_002))
    }

    @Test
    fun `a stroke ended without an event stays in place, a bit later`() {
        recorder.end(5_000)
        assertEquals("no stroke", 0, recorder.size)
        add(110f, 60f, 5_000)
        add(120f, 70f, 5_010)

        // Fills the arrays: they have to grow.
        recorder.end(5_025)
        assertEquals(listOf(2_000, 2_000, 25), lastPoint())
        assertEquals(0.5f, recorder.pressure(2))
        recorder.end(5_025)
        assertEquals("never the same time twice", listOf(2_000, 2_000, 26), lastPoint())
    }

    private fun lastPoint(): List<Int> {
        val last = recorder.size - 1
        return listOf(recorder.x(last), recorder.y(last), recorder.t(last))
    }

    @Test
    fun `a long stroke is kept entirely, and the next one starts empty`() {
        repeat(1_000) { add(100f + it, 50f, 5_000L + it) }
        val first = recorder.toPoints()
        recorder.start(0f, 0f, 20.0, 9_000)
        add(20f, 40f, 9_000)

        assertEquals(1_000, first.size)
        assertEquals(99_900, first.x(999))
        assertEquals(999, first.t(999))
        assertEquals(0.5f, first.pressure(999))
        assertPoint(1_000, 2_000, 0, recorder.toPoints())
    }

    @Test
    fun `the values of the stylus stay in their range`() {
        recorder.add(100f, 50f, 5_000, 1.3f, 2f, (-PI / 2).toFloat())
        recorder.add(110f, 50f, 5_001, Float.NaN, Float.NaN, 0f)
        val points = recorder.toPoints()

        assertEquals(1f, points.pressure(0))
        assertEquals((PI / 2).toFloat(), points.tilt(0))
        // Android's -π/2 is the 0 of ink, up to a rounding that can fall on either side of it.
        val orientation = points.orientation(0)
        assertTrue(orientation >= 0f && orientation < (2 * PI).toFloat())
        assertEquals(1f, kotlin.math.cos(orientation), 0.001f)
        assertEquals(0f, points.pressure(1))
        assertEquals((PI / 2).toFloat(), points.orientation(1), 0.001f)
    }

    @Test
    fun `a tap is short and in place`() {
        add(110f, 60f, 5_000)
        assertTrue(recorder.isTap(slopPx = 5f, timeMs = 200))
        add(112f, 57f, 5_200)
        assertTrue(recorder.isTap(slopPx = 5f, timeMs = 200))
        assertFalse("too large", recorder.isTap(slopPx = 2.5f, timeMs = 200))
        add(112f, 57f, 5_201)
        assertFalse("too long", recorder.isTap(slopPx = 5f, timeMs = 200))
    }

    @Test
    fun `a stroke that comes back to its start is no tap`() {
        add(110f, 60f, 5_000)
        add(110f, 40f, 5_010)
        add(110f, 60f, 5_020)
        assertFalse(recorder.isTap(slopPx = 5f, timeMs = 200))
    }

    private fun assertPoint(x: Int, y: Int, t: Int, points: StrokePoints) {
        assertEquals(listOf(1, x, y, t), listOf(points.size, points.x(0), points.y(0), points.t(0)))
    }

    private fun add(x: Float, y: Float, timeMs: Long) = recorder.add(x, y, timeMs, 0.5f, 0f, 0f)
}
