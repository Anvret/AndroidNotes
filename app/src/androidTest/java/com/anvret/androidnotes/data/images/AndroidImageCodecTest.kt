package com.anvret.androidnotes.data.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.ink.cacheFile
import com.anvret.androidnotes.ink.halvesBitmap
import com.anvret.androidnotes.ink.saveTo
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it needs the real decoders. */
@RunWith(AndroidJUnit4::class)
class AndroidImageCodecTest {
    private val original = cacheFile("original")
    private val reduced = cacheFile("reduced")

    @After
    fun deleteFiles() {
        original.delete()
        reduced.delete()
    }

    @Test
    fun aLargeImageIsReducedWithoutSeams() {
        halvesBitmap(5_000, 3_000).saveTo(original)
        val result = reduce(ImageType.PNG)
        assertEquals(4_000 to 2_400, result.width to result.height)
        for (y in 0 until result.height step 7) {
            assertEquals("row $y", Color.RED, result.getPixel(100, y))
            assertEquals("row $y", Color.BLUE, result.getPixel(3_900, y))
        }
    }

    @Test
    fun transparencyIsKept() {
        halvesBitmap(4_200, 100, right = Color.TRANSPARENT).saveTo(original)
        val result = reduce(ImageType.PNG)
        assertEquals(Color.RED, result.getPixel(10, 10))
        assertEquals(0, Color.alpha(result.getPixel(3_900, 10)))
    }

    @Test
    fun aPhotoIsTurnedUpright() {
        halvesBitmap(400, 200).saveTo(original, Bitmap.CompressFormat.JPEG)
        ExifInterface(original.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            saveAttributes()
        }
        assertEquals(ImageInfo(400, 200, 6), AndroidImageCodec.info(original))
        val result = reduce(ImageType.JPEG)
        assertEquals(200 to 400, result.width to result.height)
        assertTrue("the left is at the top", Color.red(result.getPixel(100, 50)) > 200)
        assertTrue(Color.blue(result.getPixel(100, 350)) > 200)
        assertEquals(UPRIGHT, AndroidImageCodec.info(reduced)?.orientation)
    }

    @Test
    fun aFileCutShortIsNotComplete() {
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG)) {
            noise().saveTo(original, format)
            assertTrue(AndroidImageCodec.isComplete(original))
            val bytes = original.readBytes()
            original.writeBytes(bytes.copyOf(bytes.size / 2))
            assertFalse("$format", AndroidImageCodec.isComplete(original))
        }
        original.writeText("not an image")
        assertNull(AndroidImageCodec.info(original))
        assertFalse(AndroidImageCodec.isComplete(original))
    }

    private fun noise(): Bitmap {
        val pixels = IntArray(300 * 300) { it * 7_919 or Color.BLACK }
        return Bitmap.createBitmap(pixels, 300, 300, Bitmap.Config.ARGB_8888)
    }

    private fun reduce(type: ImageType): Bitmap {
        val reduction = ImageReduction(checkNotNull(AndroidImageCodec.info(original)))
        assertTrue(AndroidImageCodec.reduce(original, type, reduction, reduced) {})
        return decode(reduced)
    }

    private fun decode(file: File) = checkNotNull(BitmapFactory.decodeFile(file.path))
}
