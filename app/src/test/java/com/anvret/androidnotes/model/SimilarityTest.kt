package com.anvret.androidnotes.model

import kotlin.math.PI
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarityTest {
    @Test
    fun `a resize keeps its anchor in place`() {
        val change = Similarity().apply { setScale(3.0, 10.0, 20.0) }
        assertPoint(10.0, 20.0, change, 10.0, 20.0)
        assertPoint(16.0, 14.0, change, 12.0, 18.0)
        assertEquals(3.0, change.scale, 1e-12)
    }

    @Test
    fun `a turn is clockwise, and quarter turns are exact`() {
        val change = Similarity()
        change.setTurn(90.0, 10.0, 10.0)
        // From the right of the center to below it.
        assertEquals(10.0, change.mapX(15.0, 10.0), 0.0)
        assertEquals(15.0, change.mapY(15.0, 10.0), 0.0)
        change.setTurn(-90.0, 10.0, 10.0)
        assertEquals(5.0, change.mapY(15.0, 10.0), 0.0)
        change.setTurn(45.0, 0.0, 0.0)
        assertPoint(7.0710678, 7.0710678, change, 10.0, 0.0)
        change.setTurn(360.0, 10.0, 10.0)
        assertTrue(change.isIdentity)
    }

    @Test
    fun `an inverse takes everything back`() {
        val change =
            Similarity(2.0, 0.5, 30.0, -7.0).then(Similarity().apply { setTurn(33.0, 5.0, 6.0) })
        val back = change.then(change.inverse())
        assertPoint(12.0, 34.0, back, 12.0, 34.0)
    }

    @Test
    fun `the same change can be made in pixels, from another corner`() {
        val change = Similarity().apply { setTurn(30.0, 40.0, 50.0) }
        val inPixels = change.inUnits(4.0, originX = 100.0, originY = 200.0)
        val x = change.mapX(60.0, 70.0)
        val y = change.mapY(60.0, 70.0)
        assertPoint(
            100 + 4 * x,
            200 + 4 * y,
            inPixels,
            100 + 4 * 60.0,
            200 + 4 * 70.0,
        )
    }

    @Test
    fun `the stylus of the points turns with them`() {
        val points =
            StrokePoints(
                intArrayOf(1_000, 2_000),
                intArrayOf(0, 0),
                intArrayOf(0, 8),
                pressure = floatArrayOf(0.2f, 0.3f),
                tilt = floatArrayOf(0.4f, 0.5f),
                orientation = floatArrayOf(0f, (1.75 * PI).toFloat()),
            )
        val change = Similarity().apply { setTurn(90.0, 0.0, 0.0) }
        val turned = points.changedBy(change)
        assertArrayEquals(
            floatArrayOf((PI / 2).toFloat(), (PI / 4).toFloat()),
            FloatArray(2) { turned.orientation(it) },
            1e-5f,
        )
        val expected =
            StrokePoints(
                intArrayOf(0, 0),
                intArrayOf(1_000, 2_000),
                intArrayOf(0, 8),
                pressure = floatArrayOf(0.2f, 0.3f),
                tilt = floatArrayOf(0.4f, 0.5f),
                orientation = FloatArray(2) { turned.orientation(it) },
            )
        assertEquals(expected, turned)
        assertEquals(
            "a resize turns nothing",
            1.75 * PI,
            points
                .changedBy(Similarity().apply { setScale(2.0, 0.0, 0.0) })
                .orientation(1)
                .toDouble(),
            1e-5,
        )
    }

    private fun assertPoint(
        x: Double,
        y: Double,
        change: Similarity,
        fromX: Double,
        fromY: Double,
    ) {
        assertEquals(x, change.mapX(fromX, fromY), 1e-6)
        assertEquals(y, change.mapY(fromX, fromY), 1e-6)
    }
}
