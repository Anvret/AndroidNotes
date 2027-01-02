package com.anvret.androidnotes.model

import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.data.strokes.image
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PageImageTest {
    private val device = UUID(9, 9)

    @Test
    fun `a change and its undo are each newer, even if the clock went back`() {
        val first = image(0).copy(updatedAt = 5_000)

        val locked = first.changedTo(first.copy(isLocked = true), device, now = 10)
        val undone = locked.changedTo(first, device, now = 10)

        assertEquals(first.copy(isLocked = true, deviceId = device, updatedAt = 5_001), locked)
        assertEquals(first.copy(deviceId = device, updatedAt = 5_002), undone)
        assertTrue(locked.isNewerThan(first))
        assertTrue(undone.isNewerThan(locked))
    }

    @Test
    fun `for the same date the greater device ID wins, compared as bytes`() {
        val low = image(0).copy(deviceId = UUID(1, 0))
        val high = image(0).copy(deviceId = UUID(-1, 0))

        assertTrue(high.isNewerThan(low))
        assertFalse(low.isNewerThan(high))
        assertFalse(low.isNewerThan(low))
    }

    @Test
    fun `images are drawn by order key, then by the bytes of their ID`() {
        val first = image(0).copy(id = UUID(1, 0))
        val second = image(0).copy(id = UUID(-1, 0))

        val sorted = listOf(image(1), second, first).sortedWith(PageImage.DRAWING_ORDER)

        assertEquals(listOf(first, second, image(1)), sorted)
    }

    @Test
    fun `values that cannot be drawn are refused`() {
        val invalid =
            listOf(
                { image(0).copy(width = 0) },
                { image(0).copy(height = -1) },
                { image(0).copy(rotation = Float.POSITIVE_INFINITY) },
                { ImageCrop(0.5f, 0f, 0.5f, 1f) },
                { ImageCrop(-0.1f, 0f, 1f, 1f) },
                { ImageCrop(0f, 0f, 1f, Float.NaN) },
                { AssetHash(assetHash(0).value.dropLast(1)) },
                { AssetHash("A".repeat(64)) },
                { AssetHash("../" + "a".repeat(61)) },
            )

        for (make in invalid) assertThrows(IllegalArgumentException::class.java) { make() }
    }
}
