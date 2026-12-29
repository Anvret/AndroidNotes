package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageSize
import kotlin.math.ceil

/** Where the lines or dots of a background are, in page units (mm). */
class BackgroundPattern(background: PageBackground, size: PageSize) {
    val spacingMm: Float =
        when (background) {
            PageBackground.BLANK -> 0f
            PageBackground.LINED -> 8f
            PageBackground.GRID,
            PageBackground.DOTTED -> 5f
        }

    /** Horizontal lines, or rows of dots. Row `i` is at `(i + 1) * spacingMm` from the top. */
    val rows: Int =
        if (background == PageBackground.BLANK) 0 else linesInside(size.heightMm, spacingMm)

    /** Vertical lines, or columns of dots. Column `i` is at `(i + 1) * spacingMm` from the left. */
    val columns: Int =
        when (background) {
            PageBackground.BLANK,
            PageBackground.LINED -> 0
            PageBackground.GRID,
            PageBackground.DOTTED -> linesInside(size.widthMm, spacingMm)
        }

    /** A line on the very edge of the page is left out. */
    private fun linesInside(sideMm: Float, spacingMm: Float) = ceil(sideMm / spacingMm).toInt() - 1
}
