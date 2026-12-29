package com.anvret.androidnotes.prototype

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderNode
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import kotlin.math.PI
import kotlin.math.ceil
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

/** One A4 page, drawn as three cached layers: background, highlighter, pen. */
class PrototypePage {
    private val background = RenderNode("background")
    private val layers = PrototypeTool.entries.associateWith { Layer(it.name) }
    private var recordedScale = 0f

    val strokeCount: Int
        get() = layers.values.sumOf { it.strokes.size }

    fun add(tool: PrototypeTool, stroke: Stroke) {
        val layer = layers.getValue(tool)
        layer.strokes += stroke
        layer.dirty = true
    }

    /** Records the layers that changed. Returns false if there was nothing to do. */
    fun record(renderer: CanvasStrokeRenderer, pixelsPerMm: Float): Boolean {
        val scaleChanged = pixelsPerMm != recordedScale
        recordedScale = pixelsPerMm
        if (scaleChanged) background.record(pixelsPerMm) { drawBackground(it) }
        var recorded = scaleChanged
        // The renderer bakes the scale into the meshes, so a new zoom needs a new recording.
        val strokeToScreen = Matrix().apply { setScale(pixelsPerMm, pixelsPerMm) }
        for (layer in layers.values) {
            if (!scaleChanged && !layer.dirty) continue
            layer.node.record(pixelsPerMm) { canvas ->
                for (stroke in layer.strokes) renderer.draw(canvas, stroke, strokeToScreen)
            }
            layer.dirty = false
            recorded = true
        }
        return recorded
    }

    fun draw(canvas: Canvas) {
        canvas.drawRenderNode(background)
        canvas.drawRenderNode(layers.getValue(PrototypeTool.HIGHLIGHTER).node)
        canvas.drawRenderNode(layers.getValue(PrototypeTool.PEN).node)
    }

    private fun RenderNode.record(pixelsPerMm: Float, draw: (Canvas) -> Unit) {
        val width = ceil(PAGE_WIDTH_MM * pixelsPerMm).toInt()
        val height = ceil(PAGE_HEIGHT_MM * pixelsPerMm).toInt()
        setPosition(0, 0, width, height)
        val canvas = beginRecording()
        try {
            canvas.scale(pixelsPerMm, pixelsPerMm)
            draw(canvas)
        } finally {
            endRecording()
        }
    }

    private fun drawBackground(canvas: Canvas) {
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

    private class Layer(name: String) {
        val node = RenderNode(name)
        val strokes = mutableListOf<Stroke>()
        var dirty = true
    }
}

/** A page of [STROKES_PER_PAGE] letter-sized strokes, 1 in 20 being a highlighter line. Slow. */
fun generatePage(seed: Int): PrototypePage {
    val random = Random(seed)
    val page = PrototypePage()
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
            page.add(PrototypeTool.HIGHLIGHTER, Stroke(PrototypeTool.HIGHLIGHTER.brush, inputs))
        } else {
            page.add(PrototypeTool.PEN, squiggle(random, left, top, cellWidth, cellHeight))
        }
    }
    return page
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
