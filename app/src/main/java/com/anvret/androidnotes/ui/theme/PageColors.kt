package com.anvret.androidnotes.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.anvret.androidnotes.ink.PageColors

/** The real colors of the pages, on screen and in thumbnails. The same in both modes. */
val AppColors.pageColors: PageColors
    get() =
        PageColors(
            paper = paperCream.toArgb(),
            pattern = coverSlate.copy(alpha = 0.3f).compositeOver(paperCream).toArgb(),
        )

/** The paper as it is shown in this mode. */
val AppColors.shownPaper: Color
    get() = Color(pageTheme.shown(pageColors.paper))

/** The lines and dots of the paper as they are shown in this mode. */
val AppColors.shownPattern: Color
    get() = Color(pageTheme.shown(pageColors.pattern))
