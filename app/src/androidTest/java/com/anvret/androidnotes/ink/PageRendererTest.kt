package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it reads real pixels. At 10 px per mm, a line is 2 px thick. */
@RunWith(AndroidJUnit4::class)
class PageRendererTest {
    @Test
    fun aLinedPageHasALineEvery8Millimeters() {
        val bitmap = draw(PageBackground.LINED)

        assertEquals(Color.BLACK, bitmap.getPixel(700, 80))
        assertEquals(Color.BLACK, bitmap.getPixel(700, 160))
        assertEquals(Color.WHITE, bitmap.getPixel(700, 120))
    }

    @Test
    fun aGridHasLinesBothWays() {
        val bitmap = draw(PageBackground.GRID)

        assertEquals(Color.BLACK, bitmap.getPixel(725, 50))
        assertEquals(Color.BLACK, bitmap.getPixel(750, 75))
        assertEquals(Color.WHITE, bitmap.getPixel(725, 75))
    }

    @Test
    fun aDottedPageHasDotsWithNothingBetweenThem() {
        val bitmap = draw(PageBackground.DOTTED)

        assertEquals(Color.BLACK, bitmap.getPixel(50, 50))
        assertEquals(Color.BLACK, bitmap.getPixel(750, 100))
        assertEquals(Color.WHITE, bitmap.getPixel(725, 100))
        assertEquals(Color.WHITE, bitmap.getPixel(750, 75))
    }

    private fun draw(background: PageBackground): Bitmap {
        val page =
            Page(
                id = UUID.randomUUID(),
                notebookId = UUID.randomUUID(),
                orderKey = FractionalIndex.between(null, null),
                format = PageFormat.A5,
                orientation = PageOrientation.PORTRAIT,
                background = background,
                createdAt = 0,
                updatedAt = 0,
                deletedAt = null,
                deviceId = UUID.randomUUID(),
            )
        val bitmap = Bitmap.createBitmap(1480, 2100, Bitmap.Config.ARGB_8888)
        PageRenderer(PageColors(paper = Color.WHITE, pattern = Color.BLACK))
            .draw(Canvas(bitmap), page, pixelsPerMm = 10f)
        return bitmap
    }
}
