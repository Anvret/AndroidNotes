package com.anvret.androidnotes.ui.notebook

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * Where the panels with buttons at the bottom of the canvas are, so that the canvas ignores what
 * lands on them, like on the toolbar. Main thread only.
 */
@Stable
class PanelPlacement {
    /** The corner of the canvas. It has the same origin as the [panels]. */
    var canvasOffset = Offset.Zero

    private val panels = HashMap<Any, Rect>()

    fun place(panel: Any, bounds: Rect) {
        panels[panel] = bounds
    }

    fun remove(panel: Any) {
        panels.remove(panel)
    }

    /** Whether a panel is over this point of the canvas. */
    fun covers(x: Float, y: Float): Boolean {
        val point = canvasOffset + Offset(x, y)
        return panels.values.any { it.contains(point) }
    }
}

/** Tells [placement] where this panel is, as long as it is shown. */
@Composable
internal fun Modifier.coversCanvas(placement: PanelPlacement): Modifier {
    val panel = remember { Any() }
    DisposableEffect(placement) { onDispose { placement.remove(panel) } }
    return onGloballyPositioned { placement.place(panel, it.boundsInRoot()) }
}
