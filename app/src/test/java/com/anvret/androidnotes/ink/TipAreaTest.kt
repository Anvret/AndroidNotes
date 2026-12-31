package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageSize
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TipAreaTest {
    private val page = PageSize(100f, 200f)
    private val area = TipArea()

    @Test
    fun `in place, it is nearly a disc`() {
        area.set(50f, 50f, 50f, 50f, 10f, page)
        assertEquals(PI * 100, surface(), PI * 100 * 0.05)
        assertEquals(listOf(40f, 40f, 60f, 60f), box())
    }

    @Test
    fun `a move covers the way and both ends, in every direction`() {
        for ((x, y) in listOf(70f to 50f, 30f to 50f, 50f to 90f, 50f to 10f, 20f to 80f)) {
            area.set(50f, 50f, x, y, 5f, page)
            val length = Math.hypot(x - 50.0, y - 50.0)
            assertEquals(PI * 25 + length * 10, surface(), PI * 25 * 0.05)
        }
    }

    @Test
    fun `what is beside the page is cut`() {
        area.set(100f, 200f, 100f, 200f, 10f, page)
        assertEquals("a quarter", PI * 25, surface(), PI * 25 * 0.06)
        assertEquals(listOf(90f, 190f, 100f, 200f), box())

        area.set(-50f, 100f, 150f, 100f, 5f, page)
        assertEquals("cut on both sides", 1_000.0, surface(), 0.1)
    }

    @Test
    fun `it is empty beside the page`() {
        area.set(106f, 50f, 120f, 50f, 5f, page)
        assertEquals(0, area.size)
        area.set(-5f, 50f, -5f, 60f, 5f, page)
        assertEquals("on the edge only", 0, area.size)
        // Around a corner, without touching the page.
        area.set(-30f, 5f, 5f, -30f, 5f, page)
        assertEquals(0, area.size)
    }

    private fun box() = listOf(area.left, area.top, area.right, area.bottom)

    /** Positive, or the corners would turn the other way. */
    private fun surface(): Double {
        val sum =
            (0 until area.size).sumOf {
                val next = (it + 1) % area.size
                (area.x(it) * area.y(next) - area.x(next) * area.y(it)).toDouble()
            }
        assertTrue(sum > 0)
        return sum / 2
    }
}
