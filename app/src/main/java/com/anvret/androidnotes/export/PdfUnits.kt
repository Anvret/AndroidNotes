package com.anvret.androidnotes.export

import kotlin.math.roundToInt

/** A PDF point is 1/72 inch. */
internal const val POINTS_PER_MM = 72 / 25.4f

/** Android only takes whole points: the page is at most 0.18 mm away from its real size. */
internal fun wholePoints(mm: Float): Int = (mm * POINTS_PER_MM).roundToInt()
