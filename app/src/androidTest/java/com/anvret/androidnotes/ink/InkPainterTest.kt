package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.model.Similarity
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it needs the native library of ink. At 10 px per mm. */
@RunWith(AndroidJUnit4::class)
class InkPainterTest {
    @Test
    fun aTileHasTheStrokesThatTouchIt() {
        val bitmap = checkNotNull(tile(testStroke(10 to 10, 40 to 10, color = Color.RED)))

        assertEquals(Color.RED, bitmap.getPixel(250, 100))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(250, 200))
    }

    @Test
    fun theHighlighterIsHalfTransparentUnderThePen() {
        val pen = testStroke(10 to 10, 40 to 10, color = Color.RED)
        val highlighter =
            testStroke(
                25 to 5,
                25 to 20,
                color = Color.BLUE,
                widthMm = 5,
                tool = StrokeTool.HIGHLIGHTER,
            )

        val bitmap = checkNotNull(tile(pen, highlighter))

        assertEquals(Color.RED, bitmap.getPixel(250, 100))
        assertEquals(128f, Color.alpha(bitmap.getPixel(250, 150)).toFloat(), 15f)
    }

    @Test
    fun aTileWithoutInkHasNoBitmap() {
        assertNull(tile(testStroke(100 to 100, 120 to 100, color = Color.RED)))
        val deleted = testStroke(10 to 10, 40 to 10, color = Color.RED).withDeletedAt(1, now = 1)
        assertNull(tile(deleted))
    }

    @Test
    fun aWetStrokeIsNotDrawn() {
        val stroke = testStroke(10 to 10, 40 to 10, color = Color.RED)
        val ink =
            PageInk(PageStrokes(emptyList()))
                .with(StrokeEdit(added = listOf(stroke)), wetIds = setOf(stroke.id))
        assertNull(tile(ink))
        assertNotNull(tile(ink.dried(setOf(stroke.id))))
    }

    @Test
    fun aPreviewHasTheWholePage() {
        val ink = pageInk(testStroke(100 to 200, 140 to 200, color = Color.RED, widthMm = 4))
        val request = Picture<Bitmap>(MmBox(0f, 0f, 148f, 210f)).request(ink)

        val bitmap = checkNotNull(InkPainter().paintPreview(request))

        assertEquals(222, bitmap.width)
        assertEquals(315, bitmap.height)
        assertEquals(Color.RED, bitmap.getPixel(180, 300))
    }

    @Test
    fun aPictureCanStartOutsideThePage() {
        val ink = pageInk(testStroke(-30 to 10, -10 to 10, color = Color.RED, widthMm = 4))
        val area = MmBox(-40f, 0f, 0f, 20f)

        val tile = Picture<Bitmap>(area).request(ink)
        val bitmap = checkNotNull(InkPainter().paintTile(tile, -400f, 0f, TILE_PX, TILE_PX, 10f))
        assertEquals(Color.RED, bitmap.getPixel(200, 100))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(350, 100))

        val preview = checkNotNull(InkPainter().paintPreview(Picture<Bitmap>(area).request(ink)))
        assertEquals(60, preview.width)
        assertEquals(Color.RED, preview.getPixel(30, 15))
    }

    @Test
    fun strokesAreDrawnAsTheyAreTurned() {
        // From below to the right: a quarter turn around (20, 20) makes it horizontal.
        val pen = testStroke(20 to 20, 20 to 40, color = Color.RED, widthMm = 4)
        val change = Similarity().apply { setTurn(-90.0, 20.0, 20.0) }

        val bitmap = checkNotNull(live(change, keepsWidths = false, pen))

        assertEquals(Color.RED, bitmap.getPixel(350, 200))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(200, 350))
    }

    @Test
    fun aResizeCanKeepTheWidths() {
        for (tool in StrokeTool.entries) {
            val stroke = testStroke(10 to 10, 20 to 10, color = Color.RED, widthMm = 4, tool = tool)
            // From 10 to 50, on the line at 10 mm.
            val change = Similarity().apply { setScale(4.0, 10.0, 10.0) }

            val bitmap = checkNotNull(live(change, keepsWidths = true, stroke))

            assertNotEquals("$tool", Color.TRANSPARENT, bitmap.getPixel(400, 100))
            assertEquals("$tool", Color.TRANSPARENT, bitmap.getPixel(400, 150))
        }
    }

    private fun live(change: Similarity, keepsWidths: Boolean, stroke: Stroke): Bitmap? {
        val area = MmBox(0f, 0f, 51.2f, 51.2f)
        val request = LiveRequest(pageInk(stroke), change, keepsWidths, area)
        return InkPainter().paintLive(request, pixelsPerMm = 10f)
    }

    @Test
    fun aFileWithRepeatedPointsIsStillDrawn() {
        // Every point has the time 0.
        assertNotNull(tile(testStroke(10 to 10, 10 to 10, 40 to 10, color = Color.RED)))
    }

    private fun pageInk(vararg strokes: Stroke) = PageInk(PageStrokes(strokes.toList()))

    private fun tile(vararg strokes: Stroke) = tile(pageInk(*strokes))

    private fun tile(ink: PageInk): Bitmap? {
        val picture = Picture<Bitmap>(MmBox(0f, 0f, 51.2f, 51.2f))
        return InkPainter().paintTile(picture.request(ink), 0f, 0f, TILE_PX, TILE_PX, 10f)
    }
}
