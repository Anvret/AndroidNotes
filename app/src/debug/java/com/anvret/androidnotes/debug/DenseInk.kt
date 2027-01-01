package com.anvret.androidnotes.debug

import com.anvret.androidnotes.ink.BRUSH_VERSION
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Changing it changes all the ink. */
private const val SEED = 28

/** The first page is full: it is one of those read when the notebook opens. */
private const val FULL_PAGE_EVERY = 5

/** Full pages in a row, for a fast scroll: 5 of them once blanked the screen (ADR 0003). */
internal val FULL_PAGE_RUN = 50..55
internal const val FULL_PAGE_STROKES = 2_000
internal val OTHER_PAGE_STROKES = 300..900

/** One stroke in this many is a highlighter, over the words just written. */
private const val HIGHLIGHTER_EVERY = 40

/** About what a stylus of 240 Hz gives. */
private const val POINT_INTERVAL_MS = 4

private const val MARGIN_MM = 10.0

/** Of the handwriting on a page with room. A full page is written smaller if it has to be. */
private const val MAX_LINE_HEIGHT_MM = 8.0

/** How far a letter goes along the line, as a share of the line height. */
private const val LETTER_ADVANCE = 0.45
private val WORD_LENGTHS = 3..7

/** How much the letters lean to the right. */
private const val SLANT = 0.15

/** The hand is never quite steady. */
private const val WOBBLE_MM = 0.05

private const val MICROMETERS_PER_MM = 1000

/** What page number [index] of the test notebook is like. The cycles have no common divisor. */
internal class DensePage(index: Int) {
    private val paper = PAPERS[index % PAPERS.size]
    val format: PageFormat = paper.first
    val orientation: PageOrientation = paper.second
    val background: PageBackground = PageBackground.entries[index % PageBackground.entries.size]
    val strokeCount: Int =
        if (index % FULL_PAGE_EVERY == 0 || index in FULL_PAGE_RUN) FULL_PAGE_STROKES
        else OTHER_PAGE_STROKES.random(Random(seed(index)))

    companion object {
        /** Mostly A4 portrait, as in a real notebook. */
        private val PAPERS =
            listOf(
                PageFormat.A4 to PageOrientation.PORTRAIT,
                PageFormat.A4 to PageOrientation.PORTRAIT,
                PageFormat.A5 to PageOrientation.PORTRAIT,
                PageFormat.A4 to PageOrientation.LANDSCAPE,
                PageFormat.LETTER to PageOrientation.PORTRAIT,
                PageFormat.A5 to PageOrientation.LANDSCAPE,
                PageFormat.LETTER to PageOrientation.LANDSCAPE,
            )
    }
}

private fun seed(pageIndex: Int) = SEED * 1_000_003 + pageIndex

/**
 * Lines of something that looks like handwriting, partly highlighted, in the order it was written.
 * The ink depends only on [pageIndex], [count] and the size of the page. The IDs come from [newId]:
 * they must be new in every notebook (ADR 0001).
 */
internal fun denseStrokes(
    page: Page,
    pageIndex: Int,
    count: Int,
    newId: () -> UUID = UUID::randomUUID,
): List<Stroke> {
    val random = Random(seed(pageIndex))
    val lines = Lines(page.size, count)
    val strokes = ArrayList<Stroke>(count)
    var orderKey: FractionalIndex? = null
    var pen = Brush.random(StrokeTool.PEN, random)
    var cell = 0
    var wordEnd = WORD_LENGTHS.random(random)
    repeat(count) { index ->
        val brush: Brush
        val points: StrokePoints
        if (index % HIGHLIGHTER_EVERY == HIGHLIGHTER_EVERY - 1) {
            brush = Brush.random(StrokeTool.HIGHLIGHTER, random)
            points = lines.highlight(cell - 1, random)
        } else {
            brush = pen
            points = lines.letter(cell, random)
            val line = lines.lineOf(cell)
            cell++
            if (cell == wordEnd) {
                // The space after the word.
                cell++
                wordEnd = cell + WORD_LENGTHS.random(random)
            }
            if (lines.lineOf(cell) != line) pen = Brush.random(StrokeTool.PEN, random)
        }
        val key = FractionalIndex.between(orderKey, null)
        orderKey = key
        strokes +=
            Stroke(
                id = newId(),
                deviceId = page.deviceId,
                createdAt = page.createdAt,
                updatedAt = page.createdAt,
                deletedAt = null,
                orderKey = key,
                tool = brush.tool,
                brushVersion = BRUSH_VERSION,
                color = brush.color,
                width = brush.width,
                points = points,
                opacity = brush.opacity,
            )
    }
    return strokes
}

private class Brush(val tool: StrokeTool, val color: Int, val width: Int, val opacity: Int?) {
    companion object {
        /** The widest favorites are not for writing. */
        private const val USED_WIDTHS = 3

        /** From the favorites of a new installation. */
        fun random(tool: StrokeTool, random: Random): Brush {
            val favorites = BrushSettings.defaultFor(tool)
            return Brush(
                tool,
                favorites.favoriteColors.random(random),
                favorites.favoriteWidths.take(USED_WIDTHS).random(random),
                favorites.opacity,
            )
        }
    }
}

/** The page cut in cells, one per letter or space, with enough of them for [strokeCount]. */
private class Lines(size: PageSize, strokeCount: Int) {
    private val columns: Int
    private val lineHeight: Double

    private val advance: Double
        get() = lineHeight * LETTER_ADVANCE

    init {
        val width = size.widthMm - 2 * MARGIN_MM
        val height = size.heightMm - 2 * MARGIN_MM
        // At worst, every word is short.
        val cells = strokeCount + strokeCount / WORD_LENGTHS.first + 1
        var tried = minOf(MAX_LINE_HEIGHT_MM, sqrt(width * height / (cells * LETTER_ADVANCE)))
        // Only whole lines and whole cells count.
        while ((width / (tried * LETTER_ADVANCE)).toInt() * (height / tried).toInt() < cells) {
            tried *= 0.99
        }
        lineHeight = tried
        columns = (width / advance).toInt()
    }

    fun lineOf(cell: Int): Int = cell / columns

    private fun left(cell: Int): Double = MARGIN_MM + cell % columns * advance

    private fun baseline(cell: Int): Double = MARGIN_MM + (lineOf(cell) + 0.75) * lineHeight

    fun letter(cell: Int, random: Random): StrokePoints {
        val shape = LetterShape.entries.random(random)
        val left = left(cell) + advance * random.nextDouble(0.1)
        val baseline = baseline(cell) + lineHeight * random.nextDouble(-0.04, 0.04)
        val width = advance * random.nextDouble(0.65, 0.85)
        val height = lineHeight * shape.height * random.nextDouble(0.85, 1.15)
        return penPoints(shape.durationMs.random(random), random) { progress, add ->
            val up = height * shape.y(progress)
            add(left + width * shape.x(progress) + SLANT * up, baseline - up)
        }
    }

    /** From a few cells before [lastCell] to its end, on its line. */
    fun highlight(lastCell: Int, random: Random): StrokePoints {
        val length = (lastCell % columns + 1).coerceAtMost(random.nextInt(6, 20))
        val left = left(lastCell - length + 1)
        val y = baseline(lastCell) - lineHeight * 0.2
        val rise = lineHeight * random.nextDouble(-0.1, 0.1)
        val durationMs = 200 + 50 * length
        return penPoints(durationMs, random) { progress, add ->
            add(left + length * advance * progress, y - rise * progress)
        }
    }
}

/** Across the letter, then up from the line, for a progress from 0 to 1. */
private enum class LetterShape(
    val durationMs: IntRange,
    /** As a share of the line height. */
    val height: Double,
    val x: (Double) -> Double,
    val y: (Double) -> Double,
) {
    /** As in "o" or "a". */
    ROUND(180..300, 0.3, { 0.5 + 0.5 * cos(2.2 * PI * it) }, { 0.5 + 0.5 * sin(2.2 * PI * it) }),
    /** As in "e" or "l". */
    LOOP(
        160..280,
        0.6,
        { it + 0.25 * sin(2 * PI * it) },
        { 0.5 - 0.5 * cos(2 * PI * it) },
    ),
    /** As in "n" or "u". */
    ARCHES(200..340, 0.3, { it }, { 0.5 - 0.5 * cos(3 * PI * it) }),
    /** As in "m" or "w". */
    WAVES(280..480, 0.3, { it }, { 0.5 - 0.5 * cos(5 * PI * it) }),
    /** As in "i" or "t". */
    DOWN(80..160, 0.55, { 0.4 + 0.1 * sin(PI * it) }, { 1 - it }),
    /** As in "g" or "j": it ends under the line. */
    TAIL(160..280, 0.4, { 0.7 - 0.6 * it * it }, { 1 - 1.5 * it + 0.15 * sin(2 * PI * it) }),
    /** The bar of a "t". */
    BAR(60..120, 0.4, { it }, { 1 + 0.05 * sin(PI * it) }),
    /** The dot of an "i". */
    DOT(24..48, 0.6, { 0.5 + 0.05 * it }, { 1 - 0.05 * it }),
}

/**
 * The points of a hand that starts and ends slowly.
 *
 * @param place gives its second parameter the place, in millimeters, for a progress from 0 to 1
 */
private inline fun penPoints(
    durationMs: Int,
    random: Random,
    place: (progress: Double, add: (xMm: Double, yMm: Double) -> Unit) -> Unit,
): StrokePoints {
    val size = durationMs / POINT_INTERVAL_MS + 1
    val x = IntArray(size)
    val y = IntArray(size)
    val pressure = FloatArray(size)
    val tilt = FloatArray(size)
    val orientation = FloatArray(size)
    val phase = random.nextDouble(2 * PI)
    val firmness = random.nextDouble(0.35, 0.65)
    val lean = random.nextDouble(0.5, 0.8)
    val direction = random.nextDouble(0.6, 1.0)
    for (index in 0 until size) {
        val time = index / (size - 1.0)
        val progress = time - 0.1 * sin(2 * PI * time)
        val wobble = sin(phase + 9 * time)
        place(progress) { xMm, yMm ->
            x[index] = ((xMm + WOBBLE_MM * wobble) * MICROMETERS_PER_MM).roundToInt()
            y[index] = ((yMm - WOBBLE_MM * wobble) * MICROMETERS_PER_MM).roundToInt()
        }
        val noise = random.nextDouble(-0.02, 0.02)
        pressure[index] = (firmness * (0.3 + 0.7 * sin(PI * time)) + noise).toFloat()
        tilt[index] = (lean + 0.03 * wobble + noise / 4).toFloat()
        orientation[index] = (direction + 0.05 * wobble + noise / 4).toFloat()
    }
    return StrokePoints(
        x,
        y,
        IntArray(size) { it * POINT_INTERVAL_MS },
        pressure,
        tilt,
        orientation,
    )
}
