package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.PageTheme.LIGHT
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import org.junit.Assert.assertEquals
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

        val bitmap = checkNotNull(InkPainter().paintPreview(request, PageSize(148f, 210f), LIGHT))

        assertEquals(222, bitmap.width)
        assertEquals(315, bitmap.height)
        assertEquals(Color.RED, bitmap.getPixel(180, 300))
    }

    @Test
    fun aFileWithRepeatedPointsIsStillDrawn() {
        // Every point has the time 0.
        assertNotNull(tile(testStroke(10 to 10, 10 to 10, 40 to 10, color = Color.RED)))
    }

    private fun pageInk(vararg strokes: Stroke) = PageInk(PageStrokes(strokes.toList()))

    @Test
    fun aDarkTileAndPreviewShowTheSameInvertedColor() {
        val ink = pageInk(testStroke(100 to 10, 10 to 10, color = Color.BLACK, widthMm = 4))
        val request = Picture<Bitmap>(MmBox(0f, 0f, 148f, 210f)).request(ink)

        val preview = InkPainter().paintPreview(request, PageSize(148f, 210f), PageTheme.DARK)

        assertEquals(Color.WHITE, checkNotNull(tile(ink, PageTheme.DARK)).getPixel(250, 100))
        assertEquals(Color.WHITE, checkNotNull(preview).getPixel(75, 15))
        assertEquals(Color.BLACK, checkNotNull(tile(ink)).getPixel(250, 100))
    }

    @Test
    fun aDarkStrokeHasTheColorOfTheWetOneAndTheRealOneStays() {
        val shape = StrokeShape(testStroke(10 to 10, 40 to 10, color = Color.BLACK))

        val wet = inkBrush(StrokeTool.PEN, Color.BLACK, 2_000, PageTheme.DARK)
        assertEquals(wet.colorIntArgb, shape.ink(PageTheme.DARK).brush.colorIntArgb)
        assertEquals(Color.BLACK, shape.ink.brush.colorIntArgb)
    }

    private fun tile(vararg strokes: Stroke) = tile(pageInk(*strokes))

    private fun tile(ink: PageInk, theme: PageTheme = LIGHT): Bitmap? {
        val picture = Picture<Bitmap>(MmBox(0f, 0f, 51.2f, 51.2f))
        return InkPainter().paintTile(picture.request(ink), 0, 0, TILE_PX, TILE_PX, 10f, theme)
    }
}
