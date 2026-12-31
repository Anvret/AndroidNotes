package com.anvret.androidnotes.ink

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it needs the real WebP encoder. */
@RunWith(AndroidJUnit4::class)
class WebpThumbnailPainterTest {
    @Test
    fun aThumbnailIsASmallImageOfThePageWithItsStrokes() {
        val page =
            testPage(PageBackground.BLANK).let {
                it.withFormat(it.format, PageOrientation.LANDSCAPE)
            }
        val stroke = testStroke(50 to 50, 150 to 50, color = Color.BLACK, widthMm = 10)

        val webp =
            WebpThumbnailPainter(PageColors(paper = Color.WHITE, pattern = Color.BLACK))
                .draw(page, listOf(stroke), PageTheme.LIGHT)
        val bitmap = BitmapFactory.decodeByteArray(webp, 0, webp.size)

        // 210 mm on 148 mm.
        assertEquals(600, bitmap.width)
        assertEquals(423, bitmap.height)
        // WebP is lossy: the colors are close, not equal.
        assertTrue(Color.luminance(bitmap.getPixel(286, 143)) < 0.1f)
        assertTrue(Color.luminance(bitmap.getPixel(286, 300)) > 0.9f)
    }
}
