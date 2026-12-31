package com.anvret.androidnotes.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StrokePointsTest {
    @Test
    fun `get gathers the values of one input point`() {
        val points =
            StrokePoints(
                x = intArrayOf(1, 2),
                y = intArrayOf(3, 4),
                t = intArrayOf(0, 5),
                pressure = floatArrayOf(0.1f, 0.2f),
                orientation = floatArrayOf(1f, 2f),
            )

        assertEquals(InputPoint(2, 4, 5, pressure = 0.2f, tilt = null, orientation = 2f), points[1])
    }

    @Test
    fun `changing the source array does not change the points`() {
        val x = intArrayOf(1)
        val points = StrokePoints(x, intArrayOf(2), intArrayOf(0))

        x[0] = 9

        assertEquals(1, points.x(0))
    }

    @Test
    fun `points are equal when all their values are`() {
        fun points(tilt: FloatArray?) =
            StrokePoints(intArrayOf(1), intArrayOf(2), intArrayOf(0), tilt = tilt)

        assertEquals(points(floatArrayOf(1f)), points(floatArrayOf(1f)))
        assertEquals(points(floatArrayOf(1f)).hashCode(), points(floatArrayOf(1f)).hashCode())
        assertNotEquals(points(floatArrayOf(1f)), points(null))
    }

    @Test
    fun `values of different sizes are rejected`() {
        val two = intArrayOf(1, 2)

        assertThrows(IllegalArgumentException::class.java) {
            StrokePoints(two, intArrayOf(1), two)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StrokePoints(two, two, two, pressure = floatArrayOf(1f))
        }
    }

    @Test
    fun `moved points keep everything but their place`() {
        val points =
            StrokePoints(
                intArrayOf(1, 2),
                intArrayOf(3, 4),
                intArrayOf(0, 8),
                pressure = floatArrayOf(0.1f, 0.2f),
            )
        val moved = points.movedBy(10, -20)
        assertEquals(InputPoint(x = 12, y = -16, t = 8, pressure = 0.2f), moved[1])
        assertEquals(points, moved.movedBy(-10, 20))
    }
}
