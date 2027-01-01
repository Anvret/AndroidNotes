package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageTheme
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it reads real pixels, at 5 px per mm. */
@RunWith(AndroidJUnit4::class)
class ImageRendererTest {
    private val whole = DecodedPart(halvesBitmap(400, 200), PixelRegion(0, 0, 400, 200), 400, 200)

    @Test
    fun anImageIsAtItsPlaceWithItsRealColorsInBothThemes() {
        for (theme in PageTheme.entries) {
            val page = draw(testImage(), theme)
            assertEquals(Color.RED, page.at(52, 100))
            assertEquals(Color.BLUE, page.at(88, 109))
            assertEquals(Color.TRANSPARENT, page.at(48, 100))
            assertEquals(Color.TRANSPARENT, page.at(70, 111))
        }
    }

    @Test
    fun anImageIsTurnedClockwiseAroundItsCenter() {
        val page = draw(testImage().copy(rotation = (PI / 2).toFloat()))
        assertEquals(Color.RED, page.at(70, 82))
        assertEquals(Color.BLUE, page.at(70, 118))
        assertEquals(Color.TRANSPARENT, page.at(52, 100))
    }

    @Test
    fun whatIsCutOffIsNotDrawn() {
        val page = draw(testImage().copy(crop = ImageCrop(0.5f, 0f, 1f, 1f)))
        assertEquals(Color.TRANSPARENT, page.at(52, 100))
        assertEquals(Color.BLUE, page.at(88, 100))
    }

    @Test
    fun aMissingImageHasAFrameInItsPlace() {
        val page = Bitmap.createBitmap(740, 1050, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page).apply { scale(5f, 5f) }
        ImageRenderer().draw(canvas, testImage(), null)
        assertNotEquals(Color.TRANSPARENT, page.at(55, 100))
        assertEquals(Color.TRANSPARENT, page.at(45, 100))
    }

    @Test
    fun aFileIsDecodedAtTheSizeThatIsAsked() {
        val file = halvesBitmap(1_000, 500).saveTo(cacheFile("decoding.png"))
        val small = checkNotNull(decodeAtMost(file, ImageCrop.WHOLE, 100f, 50f)).bitmap
        assertEquals(100 to 50, small.width to small.height)
        val whole = checkNotNull(decodeAtMost(file, ImageCrop.WHOLE, 5_000f, 2_500f)).bitmap
        assertEquals("never enlarged", 1_000, whole.width)
        val tile = checkNotNull(decodeRegion(file, PixelRegion(400, 0, 600, 500), 2))
        assertEquals(100 to 250, tile.width to tile.height)
        assertEquals(Color.RED, tile.getPixel(10, 10))
        assertEquals(Color.BLUE, tile.getPixel(90, 10))
    }

    @Test
    fun onlyThePartThatShowsIsDecodedAndItStaysInPlace() {
        val file = halvesBitmap(1_000, 500).saveTo(cacheFile("part.png"))
        val crop = ImageCrop(0.6f, 0.5f, 1f, 1f)
        val part = checkNotNull(decodeAtMost(file, crop, 500f, 250f))
        assertEquals(PixelRegion(600, 250, 1_000, 500), part.region)
        assertEquals(200 to 125, part.bitmap.width to part.bitmap.height)
        assertEquals("nothing of the other half", Color.BLUE, part.bitmap.getPixel(0, 0))

        for (rotation in listOf(0f, PI.toFloat())) {
            val page = Bitmap.createBitmap(740, 1050, Bitmap.Config.ARGB_8888)
            val image = testImage().copy(crop = crop, rotation = rotation)
            ImageRenderer().draw(Canvas(page).apply { scale(5f, 5f) }, image, part)
            val side = if (rotation == 0f) 1 else -1
            assertEquals(Color.BLUE, page.at(70 + side * 10, 100 + side * 5))
            assertEquals(Color.TRANSPARENT, page.at(70 + side * 2, 100 + side * 5))
            assertEquals(Color.TRANSPARENT, page.at(70 + side * 10, 100 - side * 5))
        }
    }

    @Test
    fun aDamagedFileIsNoImage() {
        val file = cacheFile("damaged.png").apply { writeText("not an image") }
        assertNull(imageSize(file))
        assertNull(decodeAtMost(file, ImageCrop.WHOLE, 100f, 100f))
        assertNull(decodeRegion(file, PixelRegion(0, 0, 10, 10), 1))
        assertTrue(file.delete())
    }

    private fun draw(image: PageImage, theme: PageTheme = PageTheme.LIGHT): Bitmap {
        val page = Bitmap.createBitmap(740, 1050, Bitmap.Config.ARGB_8888)
        ImageRenderer(theme).draw(Canvas(page).apply { scale(5f, 5f) }, image, whole)
        return page
    }

    private fun Bitmap.at(xMm: Int, yMm: Int) = getPixel(xMm * 5, yMm * 5)
}
