package com.anvret.androidnotes.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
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

    @Test
    fun aStrokeHasItsWidthAndRoundEnds() {
        val bitmap = draw(testStroke(50 to 50, 100 to 50, 100 to 100, color = Color.RED))

        // 2 mm wide: 10 px on each side of its middle.
        assertEquals(Color.RED, bitmap.getPixel(750, 508))
        assertEquals(Color.WHITE, bitmap.getPixel(750, 512))
        assertEquals(Color.RED, bitmap.getPixel(1000, 750))
        assertEquals(Color.RED, bitmap.getPixel(492, 500))
        assertEquals(Color.WHITE, bitmap.getPixel(492, 492))
    }

    @Test
    fun aStrokeOfOnePointIsADot() {
        val bitmap = draw(testStroke(50 to 50, color = Color.RED))

        assertEquals(Color.RED, bitmap.getPixel(500, 508))
        assertEquals(Color.WHITE, bitmap.getPixel(500, 512))
    }

    @Test
    fun theHighlighterIsUnderThePenEvenWhenItComesLater() {
        val bitmap =
            draw(
                testStroke(50 to 50, 100 to 50, color = Color.RED),
                testStroke(
                    75 to 25,
                    75 to 75,
                    color = Color.YELLOW,
                    tool = StrokeTool.HIGHLIGHTER,
                ),
            )

        assertEquals(Color.RED, bitmap.getPixel(750, 500))
        // Half transparent, on white paper.
        val highlighted = bitmap.getPixel(750, 400)
        assertEquals(255, Color.red(highlighted))
        assertEquals(127f, Color.blue(highlighted).toFloat(), 1f)
    }

    @Test
    fun aHighlighterHasItsOpacity() {
        val bitmap =
            draw(
                testStroke(
                    75 to 25,
                    75 to 75,
                    color = Color.YELLOW,
                    tool = StrokeTool.HIGHLIGHTER,
                    opacity = 51,
                ),
            )

        // A fifth of yellow, on white paper.
        assertEquals(204f, Color.blue(bitmap.getPixel(750, 400)).toFloat(), 1f)
    }

    @Test
    fun aDeletedStrokeIsNotDrawn() {
        val stroke = testStroke(50 to 50, 100 to 50, color = Color.RED)

        val bitmap = draw(stroke.withDeletedAt(1, now = 1))

        assertEquals(Color.WHITE, bitmap.getPixel(750, 500))
    }

    @Test
    fun aDarkPageShowsItsPaperLinesAndInkInverted() {
        val stroke = testStroke(50 to 50, 100 to 50, color = Color.BLACK)

        val bitmap = draw(PageBackground.LINED, listOf(stroke), PageTheme.DARK)

        val paper = PageTheme.DARK.shown(Color.WHITE)
        assertEquals(paper, bitmap.getPixel(700, 120))
        assertEquals(Color.WHITE, bitmap.getPixel(700, 80))
        assertEquals(Color.WHITE, bitmap.getPixel(700, 500))
    }

    @Test
    fun aDotOnADarkPageIsInvertedToo() {
        val dot = testStroke(50 to 50, color = Color.BLACK)

        val bitmap = draw(PageBackground.BLANK, listOf(dot), PageTheme.DARK)

        assertEquals(Color.WHITE, bitmap.getPixel(500, 508))
    }

    private fun draw(vararg strokes: Stroke): Bitmap = draw(PageBackground.BLANK, strokes.toList())

    private fun draw(
        background: PageBackground,
        strokes: List<Stroke> = emptyList(),
        theme: PageTheme = PageTheme.LIGHT,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(1480, 2100, Bitmap.Config.ARGB_8888)
        PageRenderer(PageColors(paper = Color.WHITE, pattern = Color.BLACK), theme)
            .draw(
                Canvas(bitmap),
                testPage(background),
                strokes.sortedWith(Stroke.DRAWING_ORDER),
                pixelsPerMm = 10f,
            )
        return bitmap
    }
}
