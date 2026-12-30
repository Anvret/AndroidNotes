package com.anvret.androidnotes.ink

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.StrokeTool
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because it needs the native library of ink. */
@RunWith(AndroidJUnit4::class)
class InkHitTestTest {
    private val hitTest = InkHitTest()

    /** 2 mm wide, so its ink is from 9 to 11 mm. */
    private val line = StrokeShape(testStroke(10 to 10, 40 to 10, color = Color.RED))

    @Test
    fun theWidthOfTheInkAndOfTheTipCount() {
        assertTrue(touches(line, 25f, 13.5f, 25f, 13.5f, radius = 3f))
        assertFalse(touches(line, 25f, 14.5f, 25f, 14.5f, radius = 3f))
    }

    @Test
    fun aMoveTouchesWhatIsBetweenItsPoints() {
        assertTrue(touches(line, 25f, 0f, 25f, 100f, radius = 0.5f))
        assertFalse(touches(line, 60f, 0f, 60f, 100f, radius = 0.5f))
    }

    @Test
    fun theTipIsRound() {
        // The corner of a square tip would touch the end of the line, whatever its direction.
        val x = 41f + 0.85f * 5
        val y = 10f + 0.85f * 5
        assertFalse(touches(line, x, y, x, y, radius = 5f))
        assertFalse(touches(line, x + 5, y, x, y, radius = 5f))
        assertTrue(touches(line, 41f + 0.6f * 5, 10f + 0.6f * 5, 60f, 60f, radius = 5f))
    }

    @Test
    fun hiddenInkIsNotTouched() {
        // Beside the page, 148 mm wide, down to 40 mm.
        val stroke =
            StrokeShape(testStroke(152 to 10, 152 to 40, 140 to 40, color = Color.RED, widthMm = 1))
        assertFalse(touches(stroke, 147f, 15f, 147f, 25f, radius = 5f))
        assertTrue(touches(stroke, 147f, 15f, 147f, 38f, radius = 5f))
    }

    @Test
    fun aDotAndTheHighlighterAreTouchedToo() {
        val dot = StrokeShape(testStroke(10 to 10, color = Color.RED))
        assertTrue(touches(dot, 11.5f, 10f, 11.5f, 10f, radius = 1f))
        val highlighter =
            StrokeShape(
                testStroke(
                    10 to 10,
                    40 to 10,
                    color = Color.YELLOW,
                    widthMm = 8,
                    tool = StrokeTool.HIGHLIGHTER,
                ),
            )
        assertTrue(touches(highlighter, 25f, 14f, 25f, 14f, radius = 1f))
        assertFalse(touches(highlighter, 25f, 16f, 25f, 16f, radius = 1f))
    }

    @Test
    fun theLineOfTheLassoTouchesTheRealInk() {
        val ink = PageInk(PageStrokes(listOf(line.stroke)))
        val page = PageSize(148f, 210f)
        // Its lower side goes along the line, 0.5 mm inside the ink, then 0.5 mm below it.
        for ((bottom, isEnclosed) in listOf(10.5f to false, 11.5f to true)) {
            val loop = LassoLoop().apply { start(stepMm = 0.1f) }
            for ((x, y) in listOf(5f to 5f, 45f to 5f, 45f to bottom, 5f to bottom)) loop.add(x, y)
            val touched = loop.findStrokes(ink, page, LassoMode.TOUCHED, hitTest)
            val enclosed = loop.findStrokes(ink, page, LassoMode.ENCLOSED, hitTest)
            assertTrue(touched.size == 1)
            assertTrue(enclosed.size == if (isEnclosed) 1 else 0)
        }
    }

    private fun touches(
        shape: StrokeShape,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        radius: Float,
    ): Boolean {
        val area = TipArea().apply { set(fromX, fromY, toX, toY, radius, PageSize(148f, 210f)) }
        return hitTest.touches(shape, area)
    }
}
