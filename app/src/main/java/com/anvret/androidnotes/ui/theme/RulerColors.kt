package com.anvret.androidnotes.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import com.anvret.androidnotes.ink.RulerColors

/** The ink under the ruler shows through, a little. */
private const val BODY_ALPHA = 0.9f

val ColorScheme.rulerColors: RulerColors
    get() =
        RulerColors(
            body = surfaceContainer.copy(alpha = BODY_ALPHA).toArgb(),
            border = onSurfaceVariant.toArgb(),
            marks = onSurface.toArgb(),
            handles = primary.toArgb(),
        )
