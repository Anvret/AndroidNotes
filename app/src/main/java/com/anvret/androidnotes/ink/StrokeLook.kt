package com.anvret.androidnotes.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool

/**
 * The look of the strokes drawn now, saved with each of them. Version 1 is the marker and the
 * highlighter of ink 1.0.0. A new look gets the next number, and [inkBrush] keeps the old ones.
 */
const val BRUSH_VERSION = 1

const val MICROMETERS_PER_MM = 1000f

/** Half transparent: the look of version 1 for the strokes that have no opacity of their own. */
private const val HIGHLIGHTER_ALPHA = 0x80

/** How far the outline may be from the perfect one: about 0.1 px at 100% zoom. */
private const val EPSILON_MM = 0.01f

/** Ink refuses a brush of size 0. No tool makes one. */
private const val MIN_WIDTH_MM = 0.01f

/**
 * The page unit is the millimeter. The same at every zoom, so that the shape never depends on it.
 */
private const val UNIT_LENGTH_CM = 0.1f

/**
 * The color to draw with a [tool], transparency included. The only place that decides it, for
 * everything that shows a stroke.
 *
 * @param color the real one
 * @param opacity that of the stroke, or null for the one of its look. The pen is always opaque
 */
fun drawnColor(
    tool: StrokeTool,
    color: Int,
    opacity: Int?,
    theme: PageTheme = PageTheme.LIGHT,
): Int {
    val shown = theme.shown(tool, color)
    return when (tool) {
        StrokeTool.PEN -> shown
        StrokeTool.HIGHLIGHTER -> (shown and 0xFFFFFF) or ((opacity ?: HIGHLIGHTER_ALPHA) shl 24)
    }
}

/** The color to draw this stroke with, transparency included. */
fun Stroke.drawnColor(theme: PageTheme = PageTheme.LIGHT): Int =
    drawnColor(tool, color, opacity, theme)

/**
 * The brush of ink for a stroke. Wet and dry strokes both come here, so they look the same.
 *
 * @param color the real one
 * @param width in micrometers
 * @param opacity see [drawnColor]
 */
fun inkBrush(
    tool: StrokeTool,
    color: Int,
    width: Int,
    opacity: Int?,
    theme: PageTheme = PageTheme.LIGHT,
): Brush =
    Brush.createWithColorIntArgb(
        when (tool) {
            StrokeTool.PEN -> StockBrushes.marker(StockBrushes.MarkerVersion.V1)
            // DISCARD: a stroke that crosses itself does not get darker.
            StrokeTool.HIGHLIGHTER ->
                StockBrushes.highlighter(SelfOverlap.DISCARD, StockBrushes.HighlighterVersion.V1)
        },
        drawnColor(tool, color, opacity, theme),
        size = (width / MICROMETERS_PER_MM).coerceAtLeast(MIN_WIDTH_MM),
        epsilon = EPSILON_MM,
    )

/**
 * Adds a point, in the units of the model. Every point given to ink goes through here or
 * [inkInput]: a wet stroke, the same one once dry and the same one read from its file have exactly
 * the same points, so the same shape. The pressure and the tilt are not used by these brushes.
 */
fun MutableStrokeInputBatch.addPoint(x: Int, y: Int, t: Int) {
    add(
        InputToolType.STYLUS,
        x / MICROMETERS_PER_MM,
        y / MICROMETERS_PER_MM,
        t.toLong(),
        UNIT_LENGTH_CM,
    )
}

/** A single point. Ink keeps the object for itself: it must not be used again. */
fun inkInput(x: Int, y: Int, t: Int): StrokeInput =
    StrokeInput().apply {
        update(
            x / MICROMETERS_PER_MM,
            y / MICROMETERS_PER_MM,
            t.toLong(),
            InputToolType.STYLUS,
            UNIT_LENGTH_CM,
        )
    }

/**
 * The stroke as ink draws it, and measures it, in its real color by default. Slow: it computes the
 * whole outline.
 */
fun Stroke.toInkStroke(theme: PageTheme = PageTheme.LIGHT): androidx.ink.strokes.Stroke {
    val inputs = MutableStrokeInputBatch()
    var lastT = 0
    for (index in 0 until points.size) {
        // Ink refuses to go back in time, and the same point twice. The recorder makes neither,
        // but this may come from a file.
        val t = maxOf(points.t(index), lastT)
        val isRepeated =
            index > 0 &&
                t == lastT &&
                points.x(index) == points.x(index - 1) &&
                points.y(index) == points.y(index - 1)
        if (!isRepeated) inputs.addPoint(points.x(index), points.y(index), t)
        lastT = t
    }
    return androidx.ink.strokes.Stroke(inkBrush(tool, color, width, opacity, theme), inputs)
}
