package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import kotlin.math.PI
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

    // Images. This one is 80 x 60 mm, in the middle at (100, 150): from 60 to 140, and 120 to 180.

    @Test
    fun `an image is touched by the line or inside, and enclosed only when it is all inside`() {
        draw(50 to 110, 150 to 110, 150 to 190, 50 to 190)
        for (mode in LassoMode.entries) assertTrue("$mode, around it", selects(mode, image(0)))
        draw(50 to 110, 100 to 110, 100 to 190, 50 to 190)
        assertTrue(selects(LassoMode.TOUCHED, image(0)))
        assertFalse("half of it", selects(LassoMode.ENCLOSED, image(0)))
        draw(10 to 10, 50 to 10, 50 to 190, 10 to 190)
        for (mode in LassoMode.entries) assertFalse("$mode, beside", selects(mode, image(0)))
        // Its box is around the image, but not the loop itself.
        draw(20 to 20, 20 to 280, 190 to 280, 190 to 270, 30 to 270, 30 to 20)
        for (mode in LassoMode.entries) assertFalse("$mode, an L", selects(mode, image(0)))
    }

    @Test
    fun `a loop drawn inside an image does not select it, one over its edge does`() {
        // Notes written on a photo are selected without it.
        draw(90 to 140, 110 to 140, 110 to 160, 90 to 160)
        for (mode in LassoMode.entries) assertFalse("$mode, inside", selects(mode, image(0)))
        // Even around its middle, on an image that fills the page.
        val page = image(0).copy(width = 400_000, height = 600_000)
        for (mode in LassoMode.entries) assertFalse("$mode, full page", selects(mode, page))
        // One point beyond its edge is enough to touch it.
        draw(90 to 140, 110 to 140, 110 to 185, 90 to 160)
        assertTrue(selects(LassoMode.TOUCHED, image(0)))
        assertFalse(selects(LassoMode.ENCLOSED, image(0)))
    }

    @Test
    fun `what is cropped out of an image does not count`() {
        // Only its right half shows, from 100 to 140.
        val cropped = image(0).copy(crop = ImageCrop(0.5f, 0f, 1f, 1f))
        draw(90 to 110, 150 to 110, 150 to 190, 90 to 190)
        assertTrue(selects(LassoMode.ENCLOSED, cropped))
        assertFalse(selects(LassoMode.ENCLOSED, image(0)))
        draw(50 to 110, 90 to 110, 90 to 190, 50 to 190)
        assertFalse(selects(LassoMode.TOUCHED, cropped))
        // Upside down, it is the left half that shows.
        val turned = cropped.copy(rotation = PI.toFloat())
        assertTrue(selects(LassoMode.TOUCHED, turned))
        assertFalse("from 60 to 100", selects(LassoMode.ENCLOSED, turned))
    }

    @Test
    fun `the corners of a turned image count, not the box around it`() {
        // A square of 40 mm on its corner: 28.3 mm from its middle to each corner.
        val turned = image(0).copy(width = 40_000, height = 40_000, rotation = (PI / 4).toFloat())
        draw(75 to 125, 85 to 125, 85 to 135, 75 to 135)
        assertFalse("in a corner of its box", selects(LassoMode.TOUCHED, turned))
        draw(79 to 129, 121 to 129, 121 to 171, 79 to 171)
        assertFalse("its corners are outside", selects(LassoMode.ENCLOSED, turned))
        draw(71 to 121, 129 to 121, 129 to 179, 71 to 179)
        assertTrue(selects(LassoMode.ENCLOSED, turned))
    }

    @Test
    fun `the part of an image beyond the edge is neither touched nor left out`() {
        // From 160 to 240: 50 mm show.
        val cut = image(0).copy(centerX = 200_000)
        draw(150 to 110, 220 to 110, 220 to 190, 150 to 190)
        assertTrue(selects(LassoMode.ENCLOSED, cut))
        draw(215 to 110, 260 to 110, 260 to 190, 215 to 190)
        assertFalse(selects(LassoMode.TOUCHED, cut))
        val hidden = image(0).copy(centerX = 251_000)
        draw(150 to 110, 300 to 110, 300 to 190, 150 to 190)
        for (mode in LassoMode.entries) assertFalse(selects(mode, hidden))
    }

    @Test
    fun `locked and deleted images are never selected, the others keep their order`() {
        val images =
            listOf(
                image(0),
                image(1).copy(isLocked = true),
                image(2).copy(deletedAt = 1),
                image(3),
            )
        draw(50 to 110, 150 to 110, 150 to 190, 50 to 190)
        for (mode in LassoMode.entries) {
            assertEquals(listOf(images[0], images[3]), loop.findImages(images, page, mode))
        }
    }

    private fun selects(mode: LassoMode, image: PageImage) =
        loop.findImages(listOf(image), page, mode).isNotEmpty()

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
