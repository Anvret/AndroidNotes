package com.anvret.androidnotes.prototype

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

const val PAGE_WIDTH_MM = 210f
const val PAGE_HEIGHT_MM = 297f
const val STROKES_PER_PAGE = 2_000

private const val GRID_MM = 5f

// About 0.1 px at 100% zoom, the starting point given by the Brush documentation.
private const val EPSILON_MM = 0.01f

/** Sizes are in millimeters, the page unit. */
enum class PrototypeTool(val brush: Brush) {
    PEN(
        Brush.createWithColorIntArgb(
            StockBrushes.marker(),
            0xFF1C1B1F.toInt(),
            size = 0.5f,
            epsilon = EPSILON_MM,
        ),
    ),
    HIGHLIGHTER(
        Brush.createWithColorIntArgb(
            StockBrushes.highlighter(SelfOverlap.DISCARD),
            0x80FFD600.toInt(),
            size = 5f,
            epsilon = EPSILON_MM,
        ),
    ),
}

/** A dry stroke, with its bounds in millimeters. */
class PageStroke(val stroke: Stroke, val tool: PrototypeTool) {
    val bounds: RectF = inputBounds(stroke)
}

/**
 * One A4 page. [strokes] is replaced, never changed, so a worker thread can read the list it was
 * given while the main thread adds a stroke.
 */
class PrototypePage(initial: List<PageStroke> = emptyList()) {
    @Volatile
    var strokes: List<PageStroke> = initial
        private set

    val strokeCount: Int
        get() = strokes.size

    fun add(tool: PrototypeTool, stroke: Stroke) {
        strokes = strokes + PageStroke(stroke, tool)
    }
}

/** The inputs grown by the brush size: a little larger than the ink, never smaller. */
private fun inputBounds(stroke: Stroke): RectF {
    val inputs = stroke.inputs
    val bounds = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
    for (index in 0 until inputs.size) {
        val input = inputs.get(index)
        bounds.union(input.x, input.y)
    }
    val margin = stroke.brush.size
    bounds.inset(-margin, -margin)
    return bounds
}

/** White sheet with a 5 mm grid, in millimeters. */
fun drawPageBackground(canvas: Canvas) {
    canvas.drawColor(Color.WHITE)
    // Width 0 is a hairline: one pixel at any zoom.
    val paint = Paint().apply { color = 0xFFD0D7E2.toInt() }
    var x = GRID_MM
    while (x < PAGE_WIDTH_MM) {
        canvas.drawLine(x, 0f, x, PAGE_HEIGHT_MM, paint)
        x += GRID_MM
    }
    var y = GRID_MM
    while (y < PAGE_HEIGHT_MM) {
        canvas.drawLine(0f, y, PAGE_WIDTH_MM, y, paint)
        y += GRID_MM
    }
}

/** A page of [STROKES_PER_PAGE] letter-sized strokes, 1 in 20 being a highlighter line. Slow. */
fun generatePage(seed: Int): PrototypePage {
    val random = Random(seed)
    val strokes = ArrayList<PageStroke>(STROKES_PER_PAGE)
    val columns = 40
    val rows = STROKES_PER_PAGE / columns
    val cellWidth = PAGE_WIDTH_MM / columns
    val cellHeight = PAGE_HEIGHT_MM / rows
    for (index in 0 until STROKES_PER_PAGE) {
        val left = index % columns * cellWidth
        val top = index / columns * cellHeight
        if (index % 20 == 0) {
            val inputs = MutableStrokeInputBatch()
            for (step in 0..20) {
                inputs.add(InputToolType.STYLUS, left + step, top + cellHeight / 2, step * 5L)
            }
            val stroke = Stroke(PrototypeTool.HIGHLIGHTER.brush, inputs)
            strokes += PageStroke(stroke, PrototypeTool.HIGHLIGHTER)
        } else {
            val stroke = squiggle(random, left, top, cellWidth, cellHeight)
            strokes += PageStroke(stroke, PrototypeTool.PEN)
        }
    }
    return PrototypePage(strokes)
}

/** A loop that moves to the right, close to a handwritten letter. */
private fun squiggle(
    random: Random,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
): Stroke {
    val points = 30
    val turns = 1f + random.nextFloat() * 2f
    val phase = random.nextFloat() * 2f * PI.toFloat()
    val inputs = MutableStrokeInputBatch()
    for (step in 0 until points) {
        val progress = step / (points - 1f)
        val angle = phase + progress * turns * 2f * PI.toFloat()
        val x = left + width * (0.2f + 0.5f * progress + 0.15f * cos(angle))
        val y = top + height * (0.5f + 0.3f * sin(angle))
        inputs.add(InputToolType.STYLUS, x, y, step * 5L)
    }
    return Stroke(PrototypeTool.PEN.brush, inputs)
}
