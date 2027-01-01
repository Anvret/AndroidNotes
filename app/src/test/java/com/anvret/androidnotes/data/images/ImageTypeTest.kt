package com.anvret.androidnotes.data.images

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageTypeTest {
    @get:Rule val folder = TemporaryFolder()

    private val exif = intArrayOf(0xFF, 0xE1, 0, 5, 0xFF, 0xC2, 0)
    private val table = intArrayOf(0xFF, 0xC4, 0, 3, 7)

    @Test
    fun `a progressive JPEG is found behind its other segments`() {
        // What looks like a marker inside a segment does not count.
        assertFalse(isProgressiveJpeg(*exif, *table, 0xFF, 0xC0, 0, 4, 1, 2))
        assertTrue(isProgressiveJpeg(*exif, *table, 0xFF, 0xFF, 0xC2, 0, 4, 1, 2))
        assertFalse("the pixels come first", isProgressiveJpeg(0xFF, 0xDA, 0, 2, 0xFF, 0xC2))
    }

    @Test
    fun `an interlaced PNG is found`() {
        val header = ByteArray(29)
        assertFalse(isProgressive(file(header), ImageType.PNG))
        header[28] = 1
        assertTrue(isProgressive(file(header), ImageType.PNG))
    }

    @Test
    fun `a damaged header does not fail`() {
        assertFalse(isProgressiveJpeg())
        assertFalse(isProgressiveJpeg(0xFF, 0xE1, 0xFF, 0xFF, 1))
        assertFalse(isProgressiveJpeg(0xFF, 0xE1, 0, 0, 0xFF, 0xC2))
        assertFalse(isProgressiveJpeg(1, 2, 3))
        assertFalse(isProgressive(file(ByteArray(3)), ImageType.PNG))
        assertNull(ImageType.of(file(ByteArray(0))))
        assertEquals(ImageType.JPEG, ImageType.of(jpeg()))
    }

    private fun isProgressiveJpeg(vararg bytes: Int) = isProgressive(jpeg(*bytes), ImageType.JPEG)

    private fun jpeg(vararg bytes: Int): File =
        file((intArrayOf(0xFF, 0xD8, *bytes, 0xFF)).map { it.toByte() }.toByteArray())

    private fun file(bytes: ByteArray) = folder.newFile().apply { writeBytes(bytes) }
}
