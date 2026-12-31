package com.anvret.androidnotes.debug

import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first pages that have every paper, each with a full page. */
private const val VARIED_PAGES = 35

class DenseInkTest {
    @Test
    fun `the notebook mixes full pages, papers and backgrounds`() {
        val pages = List(100) { DensePage(it) }

        val (full, others) = pages.partition { it.strokeCount == FULL_PAGE_STROKES }
        assertEquals(24, full.size)
        assertTrue(FULL_PAGE_RUN.count() >= 5)
        assertTrue(FULL_PAGE_RUN.all { pages[it].strokeCount == FULL_PAGE_STROKES })
        assertEquals(FULL_PAGE_STROKES, pages.first().strokeCount)
        assertTrue(others.all { it.strokeCount in OTHER_PAGE_STROKES })
        assertEquals(PageFormat.entries.toSet(), pages.map { it.format }.toSet())
        assertEquals(PageOrientation.entries.toSet(), pages.map { it.orientation }.toSet())
        assertEquals(PageBackground.entries.toSet(), pages.map { it.background }.toSet())
    }

    @Test
    fun `all the ink is inside its page`() = forVariedPages { index, strokes ->
        val size = DensePage(index).let { it.format.size(it.orientation) }
        assertEquals(DensePage(index).strokeCount, strokes.size)
        for (stroke in strokes) {
            val radius = stroke.width / 2
            val x = radius..(size.widthMm * 1000).toInt() - radius
            val y = radius..(size.heightMm * 1000).toInt() - radius
            for (point in 0 until stroke.points.size) {
                assertTrue(stroke.points.x(point) in x && stroke.points.y(point) in y)
            }
        }
    }

    @Test
    fun `strokes have new IDs and increasing order keys`() = forVariedPages { _, strokes ->
        assertEquals(strokes.size, strokes.map { it.id }.toSet().size)
        assertTrue(strokes.zipWithNext().all { (a, b) -> a.orderKey < b.orderKey })
    }

    @Test
    fun `points are those a stylus can give`() = forVariedPages { _, strokes ->
        for (points in strokes.map { it.points }) {
            assertTrue(points.size in 5..400)
            for (index in 0 until points.size) {
                assertTrue(index == 0 || points.t(index) > points.t(index - 1))
                assertTrue(points.pressure(index) in 0f..1f)
                assertTrue(points.tilt(index) in 0f..(PI / 2).toFloat())
                assertTrue(points.orientation(index) in 0f..(2 * PI).toFloat())
            }
        }
    }

    @Test
    fun `a page has both tools, several colors and several widths`() {
        for ((tool, strokes) in strokes(0).groupBy { it.tool }.also { assertEquals(2, it.size) }) {
            assertTrue("$tool", strokes.map { it.color }.toSet().size > 2)
            assertTrue("$tool", strokes.map { it.width }.toSet().size > 2)
        }
        assertEquals(FULL_PAGE_STROKES / 40, strokes(0).count { it.tool == StrokeTool.HIGHLIGHTER })
    }

    @Test
    fun `the same page always gets the same ink, with other IDs`() {
        val first = strokes(1)
        val second = strokes(1)

        val sameId = UUID.randomUUID()
        assertEquals(first.map { it.copy(id = sameId) }, second.map { it.copy(id = sameId) })
        assertTrue(first.map { it.id }.intersect(second.map { it.id }.toSet()).isEmpty())
        assertNotEquals(first.first().points, strokes(2).first().points)
    }

    private fun forVariedPages(check: (index: Int, strokes: List<Stroke>) -> Unit) =
        repeat(VARIED_PAGES) { check(it, strokes(it)) }

    private fun strokes(index: Int): List<Stroke> {
        val dense = DensePage(index)
        val page = PAGE.copy(format = dense.format, orientation = dense.orientation)
        return denseStrokes(page, index, dense.strokeCount)
    }
}
