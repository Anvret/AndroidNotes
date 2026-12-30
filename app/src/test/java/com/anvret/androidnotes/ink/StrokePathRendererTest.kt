package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokePoints
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokePathRendererTest {
    @Test
    fun `a single point, or the same one several times, is a dot`() {
        assertTrue(points(5 to 5).stayInPlace())
        assertTrue(points(5 to 5, 5 to 5, 5 to 5).stayInPlace())
    }

    @Test
    fun `a stroke that moves is a line, even when it comes back`() {
        assertFalse(points(5 to 5, 6 to 5, 5 to 5).stayInPlace())
        assertFalse(points(5 to 5, 5 to 5, 5 to 6).stayInPlace())
    }

    private fun points(vararg points: Pair<Int, Int>) =
        StrokePoints(
            x = IntArray(points.size) { points[it].first },
            y = IntArray(points.size) { points[it].second },
            t = IntArray(points.size) { it },
        )
}
