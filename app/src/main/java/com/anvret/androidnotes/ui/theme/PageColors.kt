package com.anvret.androidnotes.ui.theme

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.anvret.androidnotes.ink.PageColors

/** How pages are drawn, on screen and in thumbnails. */
val AppColors.pageColors: PageColors
    get() =
        PageColors(
            paper = paperCream.toArgb(),
            pattern = coverSlate.copy(alpha = 0.3f).compositeOver(paperCream).toArgb(),
        )
