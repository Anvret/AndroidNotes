package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** On an A4 page: 210 x 297 mm. */
class LassoLoopTest {
    private val page = PageSize(210f, 297f)
    private val loop = LassoLoop()

    @Test
    fun `touched selects what is inside or crosses the line, enclosed only what is inside`() {
        val inside = line(1, 30 to 30, 40 to 30)
        val crossing = line(2, 40 to 40, 80 to 40)
        val through = line(3, 5 to 25, 100 to 25)
        val outside = line(4, 70 to 70, 90 to 70)
        draw(20 to 20, 60 to 20, 60 to 60, 20 to 60)

        assertEquals(
            listOf(1, 2, 3),
            selected(LassoMode.TOUCHED, inside, crossing, through, outside),
        )
        assertEquals(listOf(1), selected(LassoMode.ENCLOSED, inside, crossing, through, outside))
    }

    @Test
    fun `the width of the ink counts`() {
        // Its line is 1 mm inside, and it is 5 mm wide.
        val wide = line(1, 30 to 58, 40 to 58, width = 5_000)
        draw(20 to 20, 60 to 20, 60 to 60, 20 to 60)
        assertEquals(listOf(1), selected(LassoMode.TOUCHED, wide))
        assertEquals(emptyList<Int>(), selected(LassoMode.ENCLOSED, wide))
        // Seen from outside.
        draw(20 to 62, 60 to 62, 60 to 90, 20 to 90)
        assertEquals(emptyList<Int>(), selected(LassoMode.TOUCHED, wide))
        draw(20 to 60, 60 to 60, 60 to 90, 20 to 90)
        assertEquals(listOf(1), selected(LassoMode.TOUCHED, wide))
    }

    @Test
    fun `an open loop is closed by a straight line`() {
        val inside = line(1, 25 to 40, 30 to 40)
        // Without its left side.
        draw(20 to 20, 60 to 20, 60 to 60, 20 to 60)
        assertEquals(listOf(1), selected(LassoMode.ENCLOSED, inside))
        val onTheClosingLine = line(2, 15 to 40, 25 to 40)
        assertEquals(listOf(2), selected(LassoMode.TOUCHED, onTheClosingLine))
        assertEquals(emptyList<Int>(), selected(LassoMode.ENCLOSED, onTheClosingLine))
    }

    @Test
    fun `a loop that crosses itself selects in each of its parts`() {
        val left = line(1, 25 to 40, 28 to 40)
        val right = line(2, 92 to 40, 95 to 40)
        val between = line(3, 60 to 22, 60 to 25)
        // An 8 lying down.
        draw(20 to 20, 100 to 60, 100 to 20, 20 to 60)
        assertEquals(listOf(1, 2), selected(LassoMode.ENCLOSED, left, right, between))

        // Two turns.
        draw(20 to 20, 60 to 20, 60 to 60, 20 to 60, 21 to 21, 59 to 21, 59 to 59, 21 to 59)
        assertEquals(listOf(4), selected(LassoMode.ENCLOSED, line(4, 40 to 40, 45 to 40)))
    }

    @Test
    fun `a straight line selects what it crosses`() {
        val crossed = line(1, 30 to 10, 30 to 50)
        draw(20 to 20, 60 to 20)
        assertEquals(listOf(1), selected(LassoMode.TOUCHED, crossed))
        assertEquals(emptyList<Int>(), selected(LassoMode.ENCLOSED, crossed))
    }

    @Test
    fun `hidden ink beyond the edge is neither touched nor left out`() {
        val cut = line(1, 190 to 40, 250 to 40)
        // Around the visible part. Its right side crosses the hidden one.
        draw(180 to 30, 220 to 30, 220 to 50, 180 to 50)
        assertEquals(listOf(1), selected(LassoMode.ENCLOSED, cut))
        // Only around the hidden part.
        draw(215 to 30, 260 to 30, 260 to 50, 215 to 50)
        assertEquals(emptyList<Int>(), selected(LassoMode.TOUCHED, cut))
    }

    @Test
    fun `a stroke that leaves the page and comes back is enclosed only with both parts`() {
        val twoParts = line(1, 190 to 40, 230 to 40, 230 to 100, 190 to 100)
        draw(180 to 30, 220 to 30, 220 to 50, 180 to 50)
        assertEquals(emptyList<Int>(), selected(LassoMode.ENCLOSED, twoParts))
        assertEquals(listOf(1), selected(LassoMode.TOUCHED, twoParts))
        draw(180 to 30, 220 to 30, 220 to 110, 180 to 110)
        assertEquals(listOf(1), selected(LassoMode.ENCLOSED, twoParts))
    }

    @Test
    fun `a dot can be selected, a deleted stroke cannot`() {
        val dot = line(1, 40 to 40)
        val deleted = line(2, 40 to 40, 45 to 40).withDeletedAt(1, now = 1)
        draw(20 to 20, 60 to 20, 60 to 60, 20 to 60)
        for (mode in LassoMode.entries) assertEquals(listOf(1), selected(mode, dot, deleted))
    }

    @Test
    fun `an endless loop keeps a bounded number of points and its shape`() {
        loop.start(stepMm = 0.1f)
        repeat(50_000) {
            val angle = it * 0.01
            loop.add(100 + 50 * cos(angle).toFloat(), 100 + 50 * sin(angle).toFloat())
        }
        assertTrue("${loop.size}", loop.size in 100..1_024)
        assertEquals(100f, loop.extentMm, 0.5f)
        assertTrue(loop.contains(100f, 100f))
        assertTrue(loop.contains(100f, 145f))
        assertFalse(loop.contains(100f, 155f))
    }

    private fun draw(vararg pointsMm: Pair<Int, Int>) {
        loop.start(stepMm = 0.1f)
        for ((x, y) in pointsMm) loop.add(x.toFloat(), y.toFloat())
    }

    private fun line(number: Int, vararg pointsMm: Pair<Int, Int>, width: Int = 500) =
        stroke(
                number,
                StrokeTool.PEN,
                StrokePoints(
                    IntArray(pointsMm.size) { pointsMm[it].first * 1_000 },
                    IntArray(pointsMm.size) { pointsMm[it].second * 1_000 },
                    IntArray(pointsMm.size) { it * 8 },
                ),
            )
            .copy(width = width)

    /** The numbers of the strokes. */
    private fun selected(mode: LassoMode, vararg strokes: Stroke) =
        loop.findStrokes(PageInk(PageStrokes(strokes.toList())), page, mode, PolylineHitTest).map {
            it.stroke.id.leastSignificantBits.toInt()
        }
}
