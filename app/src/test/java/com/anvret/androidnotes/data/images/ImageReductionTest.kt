package com.anvret.androidnotes.data.images

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageReductionTest {
    @Test
    fun `a small upright image is kept as it is`() {
        val reduction = reduction(4_000, 3_000)
        assertFalse(reduction.isNeeded)
        assertTrue(reduction(4_001, 10).isNeeded)
        assertTrue("turned", reduction(100, 50, orientation = 6).isNeeded)
    }

    @Test
    fun `the longest side becomes 4000 pixels and the proportions stay`() {
        val reduction = reduction(9_000, 12_000)
        assertEquals(3_000, reduction.width)
        assertEquals(4_000, reduction.height)
        assertEquals("then scaled by 1.5", 2, reduction.sample)
        assertEquals("never empty", 1, reduction(100_000, 1).height)
        assertEquals("not enlarged", 50, reduction(100, 50, orientation = 3).height)
    }

    @Test
    fun `the sides are swapped when the image is on its side`() {
        val reduction = reduction(8_000, 6_000, orientation = 6)
        assertEquals(3_000, reduction.uprightWidth)
        assertEquals(4_000, reduction.uprightHeight)
        assertEquals(4_000, reduction(8_000, 6_000, orientation = 3).uprightWidth)
    }

    /** Where the top left corner of the stored pixels is seen, for each orientation of EXIF. */
    @Test
    fun `each orientation puts the first pixel where it is seen`() {
        val (left, top, right, bottom) = listOf(0f, 0f, 100f, 50f)
        val firstPixel =
            mapOf(
                1 to (left to top),
                2 to (right to top),
                3 to (right to bottom),
                4 to (left to bottom),
            )
        for ((orientation, place) in firstPixel) {
            assertEquals(place, reduction(100, 50, orientation).upright(0f, 0f))
        }
        // The upright image is 50 x 100. The first row goes down or up from the first pixel.
        assertEquals(0f to 0f, reduction(100, 50, 5).upright(0f, 0f))
        assertEquals(0f to 100f, reduction(100, 50, 5).upright(100f, 0f))
        assertEquals(50f to 0f, reduction(100, 50, 6).upright(0f, 0f))
        assertEquals(50f to 100f, reduction(100, 50, 6).upright(100f, 0f))
        assertEquals(50f to 100f, reduction(100, 50, 7).upright(0f, 0f))
        assertEquals(50f to 0f, reduction(100, 50, 7).upright(100f, 0f))
        assertEquals(0f to 100f, reduction(100, 50, 8).upright(0f, 0f))
        assertEquals(0f to 0f, reduction(100, 50, 8).upright(100f, 0f))
    }

    @Test
    fun `the bands cover the image once, and each has the pixels it needs`() {
        for (height in listOf(1, 512, 9_001, 12_345)) {
            val reduction = reduction(5_000, height)
            val bands = reduction.bands()
            assertEquals(0, bands.first().from)
            assertEquals(reduction.height, bands.last().until)
            for ((band, next) in bands.zipWithNext()) assertEquals(band.until, next.from)
            for (band in bands) {
                assertTrue(band.sourceTop * reduction.scaleY <= band.from)
                assertTrue(band.sourceBottom * reduction.scaleY >= band.until - 1e-3f)
                assertEquals(0, band.sourceTop % reduction.sample)
                assertTrue(band.sourceBottom <= height && band.sourceTop < band.sourceBottom)
            }
        }
    }

    private fun reduction(width: Int, height: Int, orientation: Int = UPRIGHT) =
        ImageReduction(ImageInfo(width, height, orientation))

    private fun ImageReduction.upright(x: Float, y: Float): Pair<Float, Float> {
        val m = uprightMatrix()
        // Adding zero turns -0 into 0.
        return (m[0] * x + m[1] * y + m[2] + 0f) to (m[3] * x + m[4] * y + m[5] + 0f)
    }
}
