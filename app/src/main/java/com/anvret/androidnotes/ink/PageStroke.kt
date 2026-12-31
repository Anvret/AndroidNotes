package com.anvret.androidnotes.ink

import android.graphics.Path
import androidx.ink.geometry.PartitionedMesh
import androidx.ink.geometry.outlinesToPath
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.Stroke

/** Added around the points of a stroke, on top of its width: more than the brush needs. */
private const val BOUNDS_MARGIN_MM = 0.5f

/** A stroke of a loaded page. Immutable, so any thread can read it. */
class PageStroke(
    val stroke: Stroke,
    /** Finished, but still drawn by the wet layer: the dry layer must not draw it yet. */
    val isWet: Boolean,
    val shape: StrokeShape,
) {
    constructor(stroke: Stroke, isWet: Boolean) : this(stroke, isWet, StrokeShape(stroke))

    /** Whether the dry layer shows it. */
    val isShown: Boolean
        get() = !isWet && stroke.deletedAt == null

    /** The same ink with another tombstone, or once dry. */
    fun with(stroke: Stroke = this.stroke, isWet: Boolean = this.isWet) =
        PageStroke(stroke, isWet, shape)

    companion object {
        val DRAWING_ORDER: Comparator<PageStroke> = Comparator { a, b ->
            Stroke.DRAWING_ORDER.compare(a.stroke, b.stroke)
        }
    }
}

/** What the points and the brush of a stroke give, computed once. */
class StrokeShape(val stroke: Stroke) {
    /** Contains all the ink of the stroke, maybe a bit more. */
    val bounds: MmBox = boundsOf(stroke)

    /** Around the points and the width of the stroke, without the margin of [bounds]. */
    val inkBounds: MmBox
        get() {
            val margin = BOUNDS_MARGIN_MM + stroke.width / MICROMETERS_PER_MM / 2
            return MmBox(
                bounds.left + margin,
                bounds.top + margin,
                bounds.right - margin,
                bounds.bottom - margin,
            )
        }

    /**
     * The outline computed by ink. The first thread that asks for it computes it, off the main
     * thread as far as possible. In its real color.
     */
    val ink: androidx.ink.strokes.Stroke by lazy { stroke.toInkStroke() }

    /** Shares the outline of [ink]. */
    private val darkInk by lazy {
        val color = drawnColor(stroke.tool, stroke.color, PageTheme.DARK)
        ink.copy(ink.brush.copyWithColorIntArgb(color))
    }

    /** [ink] as it is shown in this [theme]. Both are kept: a theme change computes no outline. */
    fun ink(theme: PageTheme): androidx.ink.strokes.Stroke =
        when (theme) {
            PageTheme.LIGHT -> ink
            PageTheme.DARK -> darkInk
        }

    /** The outline of [ink] as a path, in mm. Must not be changed: it is shared. */
    val outline: Path by lazy { ink.shape.toPath() }

    /** Computes what drawing it needs, before and in its tile. Better off the main thread. */
    fun prepare(theme: PageTheme) {
        ink(theme)
        outline
    }

    /**
     * The outline to measure, the same in both themes. Like [ink], better computed off the main
     * thread, before its use.
     */
    val hitMesh: PartitionedMesh by lazy {
        // Otherwise the first measure pays for it, and two threads could do it at once.
        ink.shape.apply { initializeSpatialIndex() }
    }
}

/**
 * One path for the whole stroke, so that a transparent stroke crossing itself does not get darker.
 * Ink fills its outlines with the same rule: where a stroke crosses itself its outline turns twice
 * in the same direction, which "even-odd" would leave empty.
 */
fun PartitionedMesh.toPath(): Path {
    val path = Path()
    for (group in 0 until getRenderGroupCount()) path.addPath(outlinesToPath(group))
    path.fillType = Path.FillType.WINDING
    return path
}

private fun boundsOf(stroke: Stroke): MmBox {
    val points = stroke.points
    if (points.size == 0) return MmBox.EMPTY
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = Int.MIN_VALUE
    var bottom = Int.MIN_VALUE
    for (index in 0 until points.size) {
        val x = points.x(index)
        val y = points.y(index)
        if (x < left) left = x
        if (x > right) right = x
        if (y < top) top = y
        if (y > bottom) bottom = y
    }
    val margin = stroke.width / MICROMETERS_PER_MM + BOUNDS_MARGIN_MM
    return MmBox(
        left / MICROMETERS_PER_MM - margin,
        top / MICROMETERS_PER_MM - margin,
        right / MICROMETERS_PER_MM + margin,
        bottom / MICROMETERS_PER_MM + margin,
    )
}
