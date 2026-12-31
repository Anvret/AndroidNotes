package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Similarity
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val A4 = PageSize(210f, 297f)
private const val QUARTER = (PI / 2).toFloat()

class ImageGeometryTest {
    /** 80 x 60 mm, in the middle at (100, 150). */
    private val image = image(0)

    @Test
    fun `a new image is at the center, at most 60 percent of the page and keeps its proportions`() {
        assertEquals(ImagePlace(105_000, 148_500, 126_000, 94_500), newImagePlace(A4, 4_000, 3_000))
        val tall = newImagePlace(A4, 1_000, 4_000)
        assertEquals(178_200, tall.height)
        assertEquals(44_550, tall.width)
    }

    @Test
    fun `a small new image is not enlarged, except a tiny one`() {
        assertEquals(30_000, newImagePlace(A4, 300, 200).width)
        assertEquals(10_000, newImagePlace(A4, 1, 1).width)
        assertEquals("never empty", 1, newImagePlace(A4, 1, 4_000_000).width)
    }

    @Test
    fun `the middle of an image cannot leave the page`() {
        val moved = image.movedBy(1e9, -1e9, A4)
        assertEquals(208_000, moved.centerX)
        assertEquals(2_000, moved.centerY)
        assertEquals(110_000, image.movedBy(10_000.0, 0.0, A4).centerX)
    }

    @Test
    fun `an image stays on an imported page that is only a few millimeters wide`() {
        val strip = PageSize(3f, 297f)
        val moved = image.movedBy(1e9, 0.0, strip)
        assertEquals(1_500, moved.centerX)
        assertEquals(1_500, image.turnedBy(45.0, strip).centerX)
        image.resizedBy(SelectionHandle.TOP_LEFT, 1e9, 1e9, PageSize(0.01f, 0.01f))
    }

    @Test
    fun `a resize keeps the proportions and the opposite corner`() {
        val larger = image.resizedBy(SelectionHandle.BOTTOM_RIGHT, 40_000.0, 30_000.0, A4)
        assertEquals(120_000, larger.width)
        assertEquals(90_000, larger.height)
        assertEquals(60_000, larger.centerX - larger.width / 2)
        assertEquals(120_000, larger.centerY - larger.height / 2)
        val smaller = image.resizedBy(SelectionHandle.TOP_LEFT, 40_000.0, 30_000.0, A4)
        assertEquals(40_000, smaller.width)
        assertEquals("the right side", 140_000, smaller.centerX + smaller.width / 2)
    }

    @Test
    fun `a turned image is resized along its own diagonal`() {
        // Its bottom right corner is now at the bottom left: (100 - 30, 150 + 40).
        val turned = image.copy(rotation = QUARTER)
        val larger = turned.resizedBy(SelectionHandle.BOTTOM_RIGHT, -60_000.0, 80_000.0, A4)
        assertEquals(160_000, larger.width)
        assertEquals("anchored at (130, 110)", 70_000, larger.centerX)
        assertEquals(190_000, larger.centerY)
    }

    @Test
    fun `a resize has limits, past the opposite corner too`() {
        val tiny = image.resizedBy(SelectionHandle.BOTTOM_RIGHT, -1e9, -1e9, A4)
        assertEquals(5_000, tiny.width)
        assertEquals(3_750, tiny.height)
        val huge = image.resizedBy(SelectionHandle.BOTTOM_RIGHT, 1e9, 1e9, A4)
        assertEquals(891_000, huge.width)
        assertEquals("still reachable", 208_000, huge.centerX)
        // One that is already smaller, or larger, does not jump.
        val dot = image.copy(width = 800, height = 600)
        assertEquals(dot, dot.resizedBy(SelectionHandle.TOP_LEFT, 0.0, 0.0, A4))
        val strip = image.copy(width = 80_000, height = 20)
        assertEquals(20, strip.resizedBy(SelectionHandle.TOP_LEFT, 9e4, 0.0, A4).height)
    }

    @Test
    fun `a turn snaps to straight and stays around the middle`() {
        assertEquals(QUARTER, image.turnedBy(91.5, A4).rotation, 0f)
        assertEquals(0f, image.turnedBy(359.0, A4).rotation, 0f)
        val turned = image.turnedBy(30.0, A4)
        assertEquals((PI / 6).toFloat(), turned.rotation, 1e-6f)
        assertEquals(image.centerX, turned.centerX)
        assertEquals(
            "counted from its angle",
            60 * PI / 180,
            turned.turnedBy(30.0, A4).rotation.toDouble(),
            1e-6,
        )
    }

    @Test
    fun `a cropped image is handled by what shows of it`() {
        val cropped = image.copy(crop = ImageCrop(0.5f, 0f, 1f, 1f))
        assertFalse(cropped.contains(80f, 150f))
        assertTrue(cropped.contains(120f, 150f))
        assertEquals(120_000.0, cropped.visibleCenterX, 1.0)
        val turned = cropped.turnedBy(90.0, A4)
        assertEquals("turns around it", 120_000.0, turned.visibleCenterX, 1.0)
        assertEquals(150_000.0, turned.visibleCenterY, 1.0)
        val smaller = cropped.resizedBy(SelectionHandle.BOTTOM_RIGHT, -20_000.0, -30_000.0, A4)
        assertEquals(
            "the left side of the crop",
            100_000.0,
            smaller.visibleCenterX - smaller.visibleWidth / 2,
            2.0,
        )
    }

    @Test
    fun `a turned image is touched where it shows`() {
        assertTrue(image.contains(135f, 150f))
        assertFalse(image.contains(100f, 185f))
        val turned = image.copy(rotation = QUARTER)
        assertFalse(turned.contains(135f, 150f))
        assertTrue(turned.contains(100f, 185f))
    }

    @Test
    fun `the topmost image is touched, but neither a deleted nor a locked one`() {
        val images =
            listOf(image, image(1), image(2).copy(isLocked = true), image(3).copy(deletedAt = 5))
        assertEquals(image(1), images.imageAt(100f, 150f, 0f))
        assertEquals(images[2], images.imageAt(100f, 150f, 0f, withLocked = true))
        assertNull(images.imageAt(10f, 10f, 0f))
    }

    @Test
    fun `a tiny image is touched from near, unless another one is right under the finger`() {
        val tiny = image(1).copy(width = 100, height = 100, centerX = 145_000)
        assertEquals(tiny, listOf(image, tiny).imageAt(148f, 150f, 10f))
        assertEquals(image, listOf(image, tiny).imageAt(139f, 150f, 20f))
    }

    @Test
    fun `the visible part is in fractions of the image`() {
        assertEquals(ImageCrop.WHOLE, image.partIn(MmBox(0f, 0f, 210f, 297f)))
        assertEquals(ImageCrop(0f, 0f, 0.5f, 1f), image.partIn(MmBox(0f, 0f, 100f, 297f)))
        assertNull(image.partIn(MmBox(0f, 0f, 50f, 297f)))
        val turned = image.copy(rotation = QUARTER)
        // Its left is at the top now.
        val part = turned.partIn(MmBox(0f, 0f, 210f, 150f))!!
        assertEquals(0f, part.left, 1e-4f)
        assertEquals(0.5f, part.right, 1e-4f)
    }

    // Crop

    @Test
    fun `a handle of the crop moves its sides only, inside the image`() {
        val whole = ImageCrop.WHOLE
        val corner = image.cropMovedBy(whole, CropHandle.TOP_LEFT, 20_000.0, 15_000.0)
        assertCrop(ImageCrop(0.25f, 0.25f, 1f, 1f), corner)
        assertCrop(
            ImageCrop(0.25f, 0.25f, 0.5f, 1f),
            image.cropMovedBy(corner, CropHandle.RIGHT, -40_000.0, 9_000.0),
        )
        assertEquals("back to the whole image", whole, image.cropMovedBy(corner, -1e9, -1e9))
    }

    @Test
    fun `the crop of a turned image follows the finger along its own sides`() {
        // Its left side is at the top now.
        val turned = image.copy(rotation = QUARTER)
        assertCrop(
            ImageCrop(0.25f, 0f, 1f, 1f),
            turned.cropMovedBy(ImageCrop.WHOLE, CropHandle.LEFT, 7_000.0, 20_000.0),
        )
    }

    @Test
    fun `a crop has a smallest size, and one that is smaller does not jump`() {
        val smallest = image.cropMovedBy(ImageCrop.WHOLE, 1e9, 1e9)
        assertCrop(ImageCrop(1 - 5 / 80f, 1 - 5 / 60f, 1f, 1f), smallest)
        val tiny = image.copy(width = 800, height = 600)
        assertCrop(ImageCrop(0.5f, 0.5f, 1f, 1f), tiny.cropMovedBy(ImageCrop.WHOLE, 1e9, 1e9))
        val sliver = ImageCrop(0.3f, 0.3f, 0.301f, 0.301f)
        assertCrop(sliver, image.cropMovedBy(sliver, 1e9, 1e9))
    }

    @Test
    fun `what a crop keeps does not move, turned or not`() {
        for (rotation in listOf(0f, 1f, QUARTER)) {
            val turned = image.copy(rotation = rotation)
            val crop = ImageCrop(0.5f, 0f, 1f, 0.5f)
            assertEquals(turned.copy(crop = crop), turned.croppedTo(crop, A4))
            assertEquals(turned, turned.croppedTo(crop, A4).croppedTo(ImageCrop.WHOLE, A4))
        }
    }

    @Test
    fun `what a crop keeps outside the page is brought back`() {
        val beyond = image.copy(centerX = 208_000)
        val kept = beyond.croppedTo(ImageCrop(0.75f, 0f, 1f, 1f), A4)
        assertEquals(208_000.0, kept.visibleCenterX, 1.0)
        assertEquals(150_000.0, kept.visibleCenterY, 1.0)
    }

    @Test
    fun `an image cropped and enlarged again and again keeps its proportions`() {
        var zoomed = image
        repeat(10) {
            zoomed = zoomed.croppedTo(zoomed.cropMovedBy(zoomed.crop, 1e9, 1e9), A4)
            zoomed = zoomed.resizedBy(SelectionHandle.BOTTOM_RIGHT, 1e9, 1e9, A4)
        }
        assertTrue(zoomed.width <= 100_000_000)
        assertEquals(4 / 3.0, zoomed.width / zoomed.height.toDouble(), 1e-3)
    }

    private fun PageImage.cropMovedBy(from: ImageCrop, dx: Double, dy: Double) =
        cropMovedBy(from, CropHandle.TOP_LEFT, dx, dy)

    private fun assertCrop(expected: ImageCrop, actual: ImageCrop) {
        assertEquals("left", expected.left, actual.left, 1e-5f)
        assertEquals("top", expected.top, actual.top, 1e-5f)
        assertEquals("right", expected.right, actual.right, 1e-5f)
        assertEquals("bottom", expected.bottom, actual.bottom, 1e-5f)
    }

    @Test
    fun `the pixels of a part are all those that show, and at least one`() {
        val whole = ImageCrop.WHOLE.toPixels(4_000, 3_000)
        assertEquals(PixelRegion(0, 0, 4_000, 3_000), whole)
        val crop = ImageCrop(0.1f, 0.25f, 0.7f, 0.5005f)
        assertEquals(PixelRegion(400, 750, 2_800, 1_502), crop.toPixels(4_000, 3_000))
        val sliver = ImageCrop(0.99999f, 0f, 1f, 0.00001f)
        assertEquals(PixelRegion(9, 0, 10, 1), sliver.toPixels(10, 10))
    }

    // With strokes

    @Test
    fun `a change of strokes moves, resizes and turns what shows of an image the same way`() {
        val cropped = image.copy(crop = ImageCrop(0.5f, 0f, 1f, 1f), rotation = 0.3f)
        val change = Similarity()
        change.setScale(1.5, 20_000.0, 30_000.0)
        change.setBoth(change, Similarity().apply { setTurn(40.0, 90_000.0, 80_000.0) })
        val changed = cropped.changedBy(change)
        val (x, y) = cropped.visibleCenterX to cropped.visibleCenterY
        assertEquals(change.mapX(x, y), changed.visibleCenterX, 1.0)
        assertEquals(change.mapY(x, y), changed.visibleCenterY, 1.0)
        assertEquals(120_000, changed.width)
        assertEquals("the proportions stay", 90_000, changed.height)
        assertEquals(0.3 + 40 * PI / 180, changed.rotation.toDouble(), 1e-6)
        assertEquals(cropped.crop, changed.crop)
    }

    @Test
    fun `turns that add up to a whole one leave an image exactly straight`() {
        val turned =
            listOf(37.0, 120.0, 203.0).fold(image) { result, degrees ->
                result.changedBy(Similarity().apply { setTurn(degrees, 100_000.0, 150_000.0) })
            }
        assertEquals(0f, turned.rotation, 0f)
        val quarter = image.changedBy(Similarity().apply { setTurn(90.0, 0.0, 0.0) })
        assertEquals(QUARTER, quarter.rotation, 0f)
    }

    @Test
    fun `the box around an image follows its crop and its rotation`() {
        assertEquals(MmBox(60f, 120f, 140f, 180f), image.visibleBounds())
        val half = image.copy(crop = ImageCrop(0.5f, 0f, 1f, 1f))
        assertEquals(MmBox(100f, 120f, 140f, 180f), half.visibleBounds())
        val box = image.copy(rotation = QUARTER).visibleBounds()
        assertEquals(70f, box.left, 0.001f)
        assertEquals(110f, box.top, 0.001f)
        assertEquals(130f, box.right, 0.001f)
        assertEquals(190f, box.bottom, 0.001f)
    }

    // Order

    @Test
    fun `forward and backward go past one image, deleted ones aside`() {
        val images = listOf(image, image(1).copy(deletedAt = 5), image(2), image(3))
        assertEquals(listOf(2, 0, 3), images.after(images.broughtForward(image)!!))
        assertEquals(listOf(0, 3, 2), images.after(images.sentBackward(image(3))!!))
        assertNull(images.broughtForward(image(3)))
        assertNull(images.sentBackward(image))
        assertNull("gone", images.broughtForward(image(9)))
        assertNull(images.sentBackward(image(9)))
    }

    @Test
    fun `images with equal keys can be reordered, and no key is used twice`() {
        val key = FractionalIndex("a0")
        val images = List(3) { image(it).copy(orderKey = key) }
        val forward = images.broughtForward(images[0])!!
        assertEquals(listOf(1, 2, 0), images.after(forward))
        val backward = images.sentBackward(images[2])!!
        assertEquals(listOf(2, 0, 1), images.after(backward))
        val hidden = image(3).copy(orderKey = forward.orderKey, deletedAt = 5)
        assertTrue((images + hidden).broughtForward(images[0])!!.orderKey < hidden.orderKey)
    }

    /** The numbers of the images from the bottom once one is [changed]. */
    private fun List<PageImage>.after(changed: PageImage) = map {
        if (it.id == changed.id) changed else it
    }
        .filter { it.deletedAt == null }
        .sortedWith(PageImage.DRAWING_ORDER)
        .map { it.id.leastSignificantBits.toInt() }
}
