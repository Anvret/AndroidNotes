package com.anvret.androidnotes.prototype

import android.graphics.PathIterator
import com.anvret.androidnotes.ink.drawnColor
import com.anvret.androidnotes.ink.toInkStroke
import com.anvret.androidnotes.ink.toPath
import com.anvret.androidnotes.model.Stroke

/** The exact outline of ink, as the default export of v1 draws it. Needs the native ink library. */
fun Stroke.toOutlineShape(): InkShape =
    InkShape(drawnColor(tool, color), lineWidthMm = null) {
        val iterator = toInkStroke().shape.toPath().pathIterator
        val p = FloatArray(8)
        while (iterator.hasNext()) {
            when (val verb = iterator.next(p, 0)) {
                PathIterator.VERB_MOVE -> moveTo(p[0], p[1])
                PathIterator.VERB_LINE -> lineTo(p[2], p[3])
                PathIterator.VERB_QUAD ->
                    curveTo(
                        p[0] + (p[2] - p[0]) * 2 / 3,
                        p[1] + (p[3] - p[1]) * 2 / 3,
                        p[4] + (p[2] - p[4]) * 2 / 3,
                        p[5] + (p[3] - p[5]) * 2 / 3,
                        p[4],
                        p[5],
                    )
                PathIterator.VERB_CUBIC -> curveTo(p[2], p[3], p[4], p[5], p[6], p[7])
                PathIterator.VERB_CLOSE -> close()
                PathIterator.VERB_DONE -> Unit
                // The outlines of ink have none: better to know than to draw it wrong.
                else -> error("Path verb $verb")
            }
        }
    }
