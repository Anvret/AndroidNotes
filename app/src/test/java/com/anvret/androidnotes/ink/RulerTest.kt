package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulerTest {
    /** 240 x 160 mm at 100% zoom, on A4 pages of 305 mm with their gap. */
    private val session =
        testSession().apply {
            viewport.resize(2400, 1600, 10.0)
            setPages(testPages(10))
        }
    private val viewport = session.viewport
    private val ruler = session.ruler
    private val gesture = RulerGesture(ruler)

    @Test
    fun `an angle close to 0, 45 or 90 degrees is snapped`() {
        assertEquals(0.0, turned(2.0), 0.0)
        assertEquals(2.1, turned(2.1), 0.0)
        assertEquals(45.0, turned(43.0), 0.0)
        assertEquals(42.9, turned(42.9), 0.0)
        assertEquals(90.0, turned(91.5), 0.0)
        assertEquals(-45.0, turned(-46.0), 0.0)
        assertEquals(180.0, turned(178.5), 0.0)
    }

    @Test
    fun `the angle shown is the one to the horizontal`() {
        val shown =
            listOf(30.0, 120.0, 150.0, -30.0, 210.0, 90.0, 180.0).map {
                ruler.turnTo(it)
                ruler.shownAngle
            }
        assertEquals(listOf(30, 60, 30, 30, 30, 90, 0), shown)
    }

    @Test
    fun `it first shows whole on screen at every zoom`() {
        for (zoom in listOf(0.5f, 1f, 4f)) {
            val session = testSession()
            // Portrait: the narrowest.
            session.viewport.resize(1500, 2400, 10.0)
            session.setPages(testPages(10))
            session.viewport.zoomBy(zoom, 0f, 0f)
            session.viewport.scrollBy(0f, 5_000f)
            session.showRuler(true)

            val left = session.ruler.centerXMm - session.ruler.lengthMm / 2
            val right = session.ruler.centerXMm + session.ruler.lengthMm / 2
            assertTrue("left at $zoom", session.viewport.xPxOf(left) >= 0f)
            assertTrue("right at $zoom", session.viewport.xPxOf(right) <= 1500f)
            assertEquals(1200f, session.viewport.yPxOf(session.ruler.centerYMm), 0.01f)
        }
    }

    @Test
    fun `shown again, it is where it was`() {
        session.showRuler(true)
        ruler.moveTo(20.0, 50.0)
        ruler.turnTo(30.0)
        session.showRuler(false)
        assertFalse(ruler.isShown)
        session.showRuler(true)

        assertEquals(listOf(20.0, 50.0, 30.0), place() + ruler.angleDegrees)
    }

    @Test
    fun `shown again out of sight, it comes back on screen with its angle and length`() {
        session.showRuler(true)
        ruler.turnTo(30.0)
        val length = ruler.lengthMm
        session.showRuler(false)
        viewport.scrollToPage(5)
        session.showRuler(true)

        assertEquals(800f, viewport.yPxOf(ruler.centerYMm), 0.01f)
        assertEquals(listOf(30.0, length), listOf(ruler.angleDegrees, ruler.lengthMm))
    }

    @Test
    fun `it stays on its page when pages change around it`() {
        val pages = session.pages
        session.showRuler(true)
        ruler.moveTo(10.0, session.viewport.layout.topMm(1) + 40.0)

        session.setPages(testPages(2) + pages)
        assertEquals(listOf(10.0, viewport.layout.topMm(3) + 40.0), place())

        // Its page is gone: it stays in the area of the pages.
        session.setPages(pages.take(1))
        assertEquals(viewport.layout.heightMm, ruler.centerYMm, 0.0)
    }

    @Test
    fun `one finger moves it, from the place it holds`() {
        show(length = 100.0)
        assertTrue(land(1, 10.0, 105.0))
        gesture.move(1, 10.5, 105.0)
        assertFalse("a resting finger", gesture.apply(slopMm = 1.0))
        gesture.move(1, 12.0, 105.0)
        gesture.apply(slopMm = 1.0)
        gesture.move(1, 32.0, 125.0)
        assertTrue(gesture.apply(slopMm = 1.0))

        assertPlace(20.0, 120.0)
        assertEquals(100.0, ruler.lengthMm, 0.0)
    }

    @Test
    fun `a finger beside it, or on a hidden ruler, is not taken`() {
        show(length = 100.0)
        assertFalse(land(1, 0.0, 109.0))
        assertFalse(land(1, 51.0, 100.0))
        session.showRuler(false)
        assertFalse(land(1, 0.0, 100.0))
    }

    @Test
    fun `an end changes the length, within its limits, and the other end stays`() {
        show(length = 100.0)
        ruler.turnTo(90.0)
        land(1, 0.0, 145.0)
        drag(1, 0.0, 165.0)
        assertEquals(120.0, ruler.lengthMm, 1e-9)
        assertPlace(0.0, 110.0)

        drag(1, 0.0, 900.0)
        assertEquals(Ruler.MAX_LENGTH_MM, ruler.lengthMm, 0.0)
        assertEquals(50.0, ruler.centerYMm - ruler.lengthMm / 2, 1e-9)
        drag(1, 0.0, 0.0)
        assertEquals(Ruler.MIN_LENGTH_MM, ruler.lengthMm, 0.0)
        drag(1, 0.0, 145.0)
        assertEquals("back under the finger", 100.0, ruler.lengthMm, 1e-9)
    }

    @Test
    fun `a finger on the pages does nothing to it`() {
        show(length = 100.0)
        assertTrue(land(1, 0.0, 100.0))
        assertFalse(land(2, 0.0, 130.0))
        gesture.apply(slopMm = -1.0)
        gesture.move(2, 40.0, 160.0)
        gesture.apply(slopMm = -1.0)
        assertPlace(0.0, 100.0)
        gesture.lift(2)
        drag(1, 7.0, 100.0)
        assertPlace(7.0, 100.0)
    }

    @Test
    fun `a finger that may be the palm is taken, but does not move it`() {
        show(length = 100.0)
        assertTrue(gesture.land(1, 0.0, 100.0, handleMm = 8.0, canHold = false))
        drag(1, 30.0, 100.0)
        assertPlace(0.0, 100.0)
    }

    @Test
    fun `made longer than the pages, it does not jump at the next move`() {
        show(length = 100.0)
        ruler.moveTo(100.0, 100.0)
        land(1, 145.0, 100.0)
        drag(1, 245.0, 100.0)
        gesture.lift(1)
        assertPlace(150.0, 100.0)

        land(1, 100.0, 100.0)
        drag(1, 98.0, 101.0)
        assertPlace(148.0, 101.0)
        // It can only come back.
        drag(1, 120.0, 101.0)
        assertPlace(148.0, 101.0)
    }

    @Test
    fun `two fingers that only rest do not turn it, and there is no jump when they do`() {
        show(length = 100.0)
        land(1, -5.0, 100.0)
        gesture.apply(slopMm = -1.0)
        land(2, 5.0, 100.0)
        gesture.move(2, 5.0, 100.5)
        assertFalse(gesture.apply(slopMm = 1.0))
        assertEquals(0.0, ruler.angleDegrees, 0.0)
        gesture.move(2, 5.0, 101.5)
        assertFalse(gesture.apply(slopMm = 1.0))
        gesture.apply(slopMm = 1.0)
        assertEquals(0.0, ruler.angleDegrees, 0.0)
        assertPlace(0.0, 100.0)
    }

    @Test
    fun `two fingers turn it, and a slow turn leaves a snapped angle`() {
        show(length = 100.0)
        land(1, -20.0, 100.0)
        land(2, 20.0, 100.0)
        gesture.apply(slopMm = -1.0)
        val angles =
            listOf(1.0, 2.0, 3.0, 4.0).map {
                putFingers(it)
                ruler.angleDegrees
            }
        assertEquals(0.0, angles[1], 0.0)
        assertEquals(3.0, angles[2], 1e-9)
        assertEquals(4.0, angles[3], 1e-9)
        assertPlace(0.0, 100.0)
    }

    @Test
    fun `a turn goes on past half a turn`() {
        show(length = 100.0)
        land(1, -20.0, 100.0)
        land(2, 20.0, 100.0)
        gesture.apply(slopMm = -1.0)
        for (degrees in 10..200 step 10) putFingers(degrees.toDouble())
        assertEquals(200.0, ruler.angleDegrees, 1e-6)
        assertEquals(20, ruler.shownAngle)
    }

    @Test
    fun `the finger left after a turn moves it without a jump`() {
        show(length = 100.0)
        land(1, -20.0, 100.0)
        land(2, 20.0, 100.0)
        gesture.apply(slopMm = -1.0)
        gesture.lift(1)
        assertPlace(0.0, 100.0)
        gesture.move(2, 25.0, 100.0)
        gesture.apply(slopMm = 1.0)
        assertPlace(5.0, 100.0)
    }

    @Test
    fun `released, it does not follow the fingers still down`() {
        show(length = 100.0)
        land(1, 0.0, 100.0)
        gesture.release()
        gesture.move(1, 30.0, 100.0)
        assertFalse(gesture.apply(slopMm = 1.0))
        gesture.lift(1)
        assertTrue("until one lands again", land(1, 0.0, 100.0))
        drag(1, 30.0, 100.0)
        assertPlace(30.0, 100.0)
    }

    private fun turned(degrees: Double): Double {
        ruler.turnTo(degrees)
        return ruler.angleDegrees
    }

    /** Horizontal, with its center at (0, 100). */
    private fun show(length: Double) {
        session.showRuler(true)
        ruler.resizeTo(length, 1)
        ruler.moveTo(0.0, 100.0)
    }

    private fun land(id: Int, x: Double, y: Double) = gesture.land(id, x, y, handleMm = 8.0)

    /** Without the slop. */
    private fun drag(id: Int, x: Double, y: Double) {
        gesture.apply(slopMm = -1.0)
        gesture.move(id, x, y)
        gesture.apply(slopMm = -1.0)
    }

    /** Two fingers 40 mm apart around (0, 100). */
    private fun putFingers(degrees: Double) {
        val x = 20 * Math.cos(Math.toRadians(degrees))
        val y = 20 * Math.sin(Math.toRadians(degrees))
        gesture.move(1, -x, 100.0 - y)
        gesture.move(2, x, 100.0 + y)
        gesture.apply(slopMm = 1.0)
    }

    private fun place() = listOf(ruler.centerXMm, ruler.centerYMm)

    private fun assertPlace(x: Double, y: Double) {
        assertEquals(x, ruler.centerXMm, 1e-9)
        assertEquals(y, ruler.centerYMm, 1e-9)
    }
}
