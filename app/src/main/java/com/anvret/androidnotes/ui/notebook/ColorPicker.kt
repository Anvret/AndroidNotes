package com.anvret.androidnotes.ui.notebook

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.anvret.androidnotes.R

/** Every sixth of the wheel. Between two of them, a gradient gives the exact hue. */
private val HUES =
    listOf(
        Color.Red,
        Color.Yellow,
        Color.Green,
        Color.Cyan,
        Color.Blue,
        Color.Magenta,
        Color.Red,
    )

/** From the center, where the color is gray, to the edge. */
private val SATURATIONS = listOf(Color.White, Color.White.copy(alpha = 0f))

/** Chooses any color: hue and saturation on a wheel, lightness on a slider. */
@Composable
internal fun ColorPicker(color: HsvColor, onChange: (HsvColor) -> Unit) {
    val lightness = stringResource(R.string.color_lightness)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
    ) {
        ColorWheel(color, onChange)
        Row(
            horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.spacing_12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Slider(
                value = color.value,
                onValueChange = { onChange(color.copy(value = it)) },
                modifier = Modifier.weight(1f).semantics { contentDescription = lightness },
            )
            ColorSwatch(color.toArgb())
        }
    }
}

/** The colors of the lightness of [color], and a ring on [color]. */
@Composable
private fun ColorWheel(color: HsvColor, onChange: (HsvColor) -> Unit) {
    val label = stringResource(R.string.color_wheel)
    val markerRadius = dimensionResource(R.dimen.color_marker_radius)
    val markerStroke = dimensionResource(R.dimen.border_width_selected)
    val currentColor by rememberUpdatedState(color)
    val currentOnChange by rememberUpdatedState(onChange)
    Canvas(
        Modifier.size(dimensionResource(R.dimen.color_wheel_size))
            .semantics { contentDescription = label }
            .pointerInput(Unit) {
                val radius = size.width / 2f
                fun pick(place: Offset) =
                    currentOnChange(
                        currentColor.pickedAt(place.x - radius, place.y - radius, radius),
                    )
                awaitEachGesture {
                    // Consumed at once, so that the dialog does not scroll instead.
                    val down = awaitFirstDown()
                    down.consume()
                    pick(down.position)
                    drag(down.id) { change ->
                        change.consume()
                        pick(change.position)
                    }
                }
            },
    ) {
        val radius = size.minDimension / 2
        drawCircle(Brush.sweepGradient(HUES))
        drawCircle(Brush.radialGradient(SATURATIONS))
        drawCircle(Color.Black, alpha = 1 - color.value)

        val marker = center + Offset(color.wheelX(radius), color.wheelY(radius))
        val stroke = markerStroke.toPx()
        // Two rings, to be seen on any color.
        drawCircle(Color.Black, markerRadius.toPx() + stroke, marker, style = Stroke(stroke))
        drawCircle(Color.White, markerRadius.toPx(), marker, style = Stroke(stroke))
    }
}
