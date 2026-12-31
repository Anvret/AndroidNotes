package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Half the length and half the width of the ruler. */
private const val END = 50.0
private const val EDGE = Ruler.WIDTH_MM / 2

/** The width of the stroke, and where its middle goes when its side touches an edge. */
private const val WIDTH = 1.0
private const val LINE = EDGE + WIDTH / 2

/** Points are (along, across) the ruler, in mm from its center, unless said otherwise. */
class RulerGuideTest {
    private val session =
        testSession().apply {
            viewport.resize(2400, 1600, 10.0)
            setPages(testPages(3))
            showRuler(true)
            ruler.resizeTo(2 * END, 1)
            ruler.moveTo(5.0, 100.0)
        }
    private val ruler = session.ruler
    private val guide = RulerGuide()

    @Test
    fun `a stroke near an edge is a straight line along it, at every angle and zoom`() {
        for (zoom in listOf(0.5f, 2f, 4f)) {
            session.viewport.zoomBy(zoom, 1200f, 800f)
            for (degrees in listOf(0.0, 30.0, 45.0, 90.0, 137.0, 200.0, -60.0)) {
                ruler.turnTo(degrees)
                for (side in listOf(-1, 1)) {
                    assertTrue(start(0.0, side * (EDGE + 2.9)))
                    assertPoint(0.0, side * LINE, move(0.0, side * (EDGE + 2.9)))
                    assertPoint(10.0, side * LINE, move(10.0, side * (EDGE + 1)))
                    // Under the ruler, across it, still close, past its end.
                    assertPoint(20.0, side * LINE, move(20.0, 0.0))
                    assertPoint(30.0, side * LINE, move(30.0, -side * 30.0))
                    assertPoint(20.0, side * LINE, move(20.0, side * (LINE + 2.9)))
                    assertPoint(70.0, side * LINE, move(70.0, side * (LINE - 2.9)))
                }
            }
            session.viewport.zoomBy(1 / zoom, 1200f, 800f)
        }
    }

    @Test
    fun `a stroke that started on an edge leaves it when the pen goes away`() {
        ruler.turnTo(30.0)
        for (side in listOf(-1, 1)) {
            start(0.0, side * (EDGE + 1))
            assertPoint(5.0, side * LINE, move(5.0, side * (LINE + 2.9)))
            assertPoint(6.0, side * (LINE + 3.1), move(6.0, side * (LINE + 3.1)))
            // Free from then on, even close, but never under the ruler.
            assertPoint(7.0, side * (LINE + 1), move(7.0, side * (LINE + 1)))
            assertPoint(8.0, side * LINE, move(8.0, 0.0))
        }
    }

    @Test
    fun `past the end of the ruler, it leaves the line on both sides`() {
        start(40.0, EDGE + 1)
        move(45.0, EDGE + 1)
        // Around the corner first.
        assertPoint(END + WIDTH / 2, LINE, move(60.0, 0.0))
        assertPoint(61.0, 0.0, move(61.0, 0.0))

        start(40.0, EDGE + 1)
        move(60.0, LINE)
        assertPoint(61.0, 0.0, move(61.0, 0.0))
    }

    @Test
    fun `a stroke further away is free, and does not move at all`() {
        assertTrue(start(0.0, EDGE + 3.1))
        guide.move(1234.567f, 1500.25f)
        assertEquals(1234.567f, guide.xPx, 0f)
        assertEquals(1500.25f, guide.yPx, 0f)
        // Close to the edge without reaching it.
        assertPoint(3.0, LINE + 0.1, move(3.0, LINE + 0.1))
    }

    @Test
    fun `a stroke that starts under the ruler is not drawn`() {
        assertFalse(start(0.0, 0.0))
        assertFalse(start(END - 0.1, -EDGE + 1.1))
        ruler.turnTo(60.0)
        assertFalse(start(-END + 0.1, EDGE - 1.1))
        session.showRuler(false)
        assertTrue("hidden", start(0.0, 0.0))
        guide.move(12.3f, 45.6f)
        assertEquals(listOf(12.3f, 45.6f), listOf(guide.xPx, guide.yPx))
    }

    @Test
    fun `a stroke that starts just inside a long edge snaps outside it`() {
        for (side in listOf(-1, 1)) {
            assertTrue(start(0.0, side * (EDGE - 0.9)))
            assertPoint(0.0, side * LINE, move(0.0, side * (EDGE - 0.9)))
            assertPoint(9.0, side * LINE, move(9.0, 0.0))
        }
    }

    @Test
    fun `a stroke is not snapped to a line outside its page`() {
        // Just under the page, which goes from 8 to 305 mm.
        ruler.moveTo(5.0, 306 + EDGE)
        assertTrue(start(0.0, -EDGE - 2))
        assertPoint(0.0, -EDGE - 2, move(0.0, -EDGE - 2))
        assertPoint(5.0, -EDGE - 4, move(5.0, -EDGE - 4))

        // 0.3 mm of the page are left above the ruler: no room for the stroke.
        ruler.moveTo(5.0, 8.3 + EDGE)
        assertFalse(start(0.0, -EDGE - 0.1))
        ruler.moveTo(5.0, 10 + EDGE)
        assertTrue(start(0.0, -EDGE - 0.1))
        assertPoint(0.0, -LINE, move(0.0, -EDGE - 0.1))
    }

    @Test
    fun `a stroke that reaches the ruler slides along its edge`() {
        ruler.turnTo(30.0)
        start(-20.0, 30.0)
        assertPoint(-10.0, 15.0, move(-10.0, 15.0))
        assertPoint(0.0, LINE, move(0.0, 5.0))
        assertPoint(10.0, LINE, move(10.0, -40.0))
        // Back on its side, but close: still straight.
        assertPoint(12.0, LINE, move(12.0, LINE + 2.9))
        assertPoint(14.0, LINE + 3.1, move(14.0, LINE + 3.1))
        assertPoint(16.0, LINE + 1, move(16.0, LINE + 1))
    }

    @Test
    fun `a move over the whole ruler between two points does not cross it`() {
        start(0.0, -40.0)
        assertPoint(5.0, -LINE, move(5.0, 60.0))
        start(80.0, 0.0)
        assertPoint(END + WIDTH / 2, 0.0, move(-80.0, 0.0))
    }

    @Test
    fun `past the end, the stroke goes around the corner`() {
        start(40.0, 30.0)
        move(45.0, 0.0)
        assertPoint(END + WIDTH / 2, LINE, move(55.0, -3.0))
        assertPoint(55.0, -4.0, move(55.0, -4.0))
        // And back against the short side.
        assertPoint(END + WIDTH / 2, -4.0, move(45.0, -4.0))
        assertPoint(52.0, -4.0, move(52.0, -4.0))
    }

    @Test
    fun `back from the corner, it slides on the side the pen is closest to`() {
        for ((pen, expected) in
            listOf(
                Pair(45.0, LINE - 1) to Pair(45.0, LINE),
                Pair(END, 0.0) to Pair(END + WIDTH / 2, 0.0),
            )) {
            start(40.0, 30.0)
            move(45.0, 0.0)
            assertPoint(END + WIDTH / 2, LINE, move(55.0, 0.0))
            assertPoint(expected.first, expected.second, move(pen.first, pen.second))
        }
    }

    @Test
    fun `no line between two points ever goes through the ruler`() {
        val random = java.util.Random(29)
        fun place() = Pair(random.nextDouble() * 160 - 80, random.nextDouble() * 60 - 30)
        repeat(2_000) {
            val (x, y) = place()
            if (!start(x, y)) return@repeat
            var last = move(x, y)
            repeat(10) {
                val (nextX, nextY) = place()
                val next = move(nextX, nextY)
                for (step in 0..200) {
                    val along = last.first + (next.first - last.first) * step / 200
                    val across = last.second + (next.second - last.second) * step / 200
                    // Rounded to pixels: a hundredth of a millimeter does not show.
                    val isInside =
                        Math.abs(along) < END + WIDTH / 2 - 0.01 && Math.abs(across) < LINE - 0.01
                    assertFalse("($along, $across) from $last to $next", isInside)
                }
                last = next
            }
        }
    }

    @Test
    fun `a wide stroke does not go over the ruler either`() {
        start(0.0, EDGE + 4, width = 10.0)
        assertPoint(0.0, EDGE + 5, move(0.0, EDGE + 4))
        // Beside the short side, where nothing snaps.
        start(END + 1, 2.0, width = 10.0)
        assertPoint(END + 5, 2.0, move(END + 1, 2.0))
        assertPoint(END + 6, 3.0, move(END + 6, 3.0))
    }

    @Test
    fun `predicted points follow the edge and leave no trace`() {
        start(0.0, 20.0)
        move(0.0, 15.0)
        guide.mark()
        assertPoint(2.0, LINE, move(2.0, 5.0))
        assertPoint(4.0, LINE, move(4.0, -5.0))
        guide.rewind()
        // Still free, from its last real point.
        assertPoint(3.0, LINE + 1, move(3.0, LINE + 1))
    }

    @Test
    fun `a stroke is guided once the ruler held a real point, and stays so`() {
        start(0.0, 20.0)
        move(0.0, 15.0)
        guide.mark()
        move(0.0, 5.0)
        guide.rewind()
        assertFalse("only predicted", guide.isGuided)
        move(1.0, 5.0)
        move(1.0, 20.0)
        assertTrue(guide.isGuided)

        start(0.0, 20.0)
        move(0.0, 20.0)
        assertFalse("another stroke", guide.isGuided)
        start(0.0, EDGE + 1)
        move(0.0, EDGE + 1)
        assertTrue("snapped at its start", guide.isGuided)
    }

    @Test
    fun `the ruler of the start is used until the end`() {
        start(0.0, EDGE + 1)
        val before = move(10.0, 0.0)
        session.showRuler(false)
        val (x, y) = px(10.0, 0.0)
        ruler.moveTo(-50.0, 20.0)
        guide.move(x, y)
        ruler.moveTo(5.0, 100.0)
        assertPoint(before.first, before.second, output())
    }

    @Test
    fun `a point that is not a number changes nothing`() {
        start(0.0, 20.0)
        move(0.0, 5.0)
        guide.move(Float.NaN, 3f)
        assertTrue(guide.xPx.isNaN())
        assertPoint(1.0, LINE, move(1.0, 5.0))
    }

    @Test
    fun `points that fall on the same place keep only one per moment`() {
        val recorder = StrokeRecorder().apply { start(0f, 0f, 10.0, 0) }
        start(0.0, EDGE + 1)
        fun record(across: Double, timeMs: Long): Boolean {
            move(7.0, across)
            return recorder.add(guide.xPx, guide.yPx, timeMs, 0.5f, 0f, 0f)
        }
        assertTrue(record(9.0, 0))
        assertFalse(record(3.0, 0))
        assertTrue(record(-20.0, 4))
        assertFalse(record(9.0, 4))
        assertEquals(2, recorder.size)
        assertEquals(recorder.y(0), recorder.y(1))
    }

    private fun start(along: Double, across: Double, width: Double = WIDTH): Boolean {
        val (x, y) = px(along, across)
        return guide.start(ruler, session.viewport, width, x, y)
    }

    private fun move(along: Double, across: Double): Pair<Double, Double> {
        val (x, y) = px(along, across)
        guide.move(x, y)
        return output()
    }

    private fun output(): Pair<Double, Double> {
        val x = session.viewport.xMmAt(guide.xPx)
        val y = session.viewport.yMmAt(guide.yPx)
        return Pair(ruler.alongMm(x, y), ruler.acrossMm(x, y))
    }

    private fun px(along: Double, across: Double): Pair<Float, Float> {
        val x = ruler.centerXMm + along * ruler.directionX - across * ruler.directionY
        val y = ruler.centerYMm + along * ruler.directionY + across * ruler.directionX
        return Pair(session.viewport.xPxOf(x), session.viewport.yPxOf(y))
    }

    private fun assertPoint(along: Double, across: Double, actual: Pair<Double, Double>) {
        assertEquals("along", along, actual.first, 0.001)
        assertEquals("across", across, actual.second, 0.001)
    }
}
