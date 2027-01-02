package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anvret.androidnotes.R
import com.anvret.androidnotes.model.BrushSettings
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.ui.theme.AppTheme
import com.anvret.androidnotes.ui.theme.shownPaper
import kotlin.math.sqrt

/** Real size on a screen of 160 dots per inch, which is close to the mockups. */
private const val LINE_DP_PER_MM = 160 / 25.4f

/** Real sizes would not fit in a button: only their square root keeps them all apart. */
private const val DOT_DP_PER_ROOT_MM = 8f

/** The pen in the preview of the highlighter. */
private const val PREVIEW_PEN_MM = 0.5f

/** Shows a width as the mockups do: a line for the pen, a dot for the highlighter. */
@Composable
internal fun WidthMark(tool: StrokeTool, width: Int, color: Color) {
    val length = dimensionResource(R.dimen.width_mark_length)
    MarkCanvas {
        when (tool) {
            StrokeTool.PEN -> {
                val thickness = (width.toMm() * LINE_DP_PER_MM).dp.toPx()
                val size = Size(length.toPx().coerceAtLeast(thickness), thickness)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(center.x - size.width / 2, center.y - size.height / 2),
                    size = size,
                    cornerRadius = CornerRadius(thickness / 2),
                )
            }
            StrokeTool.HIGHLIGHTER -> drawCircle(color, radius = dotDiameter(width).toPx() / 2)
        }
    }
}

/** Shows the size of the eraser, on the same scale as the dots of the highlighter. */
@Composable
internal fun EraserMark(diameter: Int, color: Color) {
    val stroke = dimensionResource(R.dimen.eraser_mark_stroke)
    MarkCanvas {
        drawCircle(color, radius = dotDiameter(diameter).toPx() / 2, style = Stroke(stroke.toPx()))
    }
}

/**
 * A stroke of the highlighter in this ARGB [color], transparency included, on the paper and under a
 * line of the pen, as on a page.
 */
@Composable
internal fun OpacityPreview(color: Int) {
    val pen = BrushSettings.defaultFor(StrokeTool.PEN)
    val penColor = Color(AppTheme.colors.pageTheme.shown(StrokeTool.PEN, pen.color))
    val shape = MaterialTheme.shapes.small
    Canvas(
        Modifier.fillMaxWidth()
            .height(dimensionResource(R.dimen.opacity_preview_height))
            .clip(shape)
            .background(AppTheme.colors.shownPaper)
            .border(
                dimensionResource(R.dimen.border_width),
                MaterialTheme.colorScheme.outline,
                shape,
            ),
    ) {
        val margin = size.height / 2
        val start = Offset(margin, center.y)
        val end = Offset(size.width - margin, center.y)
        drawLine(Color(color), start, end, strokeWidth = size.height / 2)
        // Longer than the highlighter, to be seen without it too.
        drawLine(
            penColor,
            start.copy(x = margin / 2),
            end.copy(x = size.width - margin / 2),
            strokeWidth = (PREVIEW_PEN_MM * LINE_DP_PER_MM).dp.toPx(),
        )
    }
}

@Composable
private fun MarkCanvas(onDraw: DrawScope.() -> Unit) {
    val width = dimensionResource(R.dimen.tool_button_width)
    val height = dimensionResource(R.dimen.tool_button_height)
    Canvas(Modifier.size(width, height), onDraw)
}

private fun dotDiameter(micrometers: Int): Dp = (DOT_DP_PER_ROOT_MM * sqrt(micrometers.toMm())).dp
