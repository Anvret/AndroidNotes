package com.anvret.androidnotes.ink

/** How far back the pressure is compared: a lift is quicker than a change of the hand. */
private const val LIFT_WINDOW_MS = 50

/** Share of the recent pressure above which the stylus is only writing. */
private const val WRITING_PRESSURE = 0.8f

/** Share of the recent pressure under which the stylus is leaving the screen. */
private const val LEAVING_PRESSURE = 0.4f

/**
 * How much of the predicted ink to show after the last point: 1 while writing, down to 0 when the
 * pressure drops quickly. The stylus is then about to be lifted, and what is predicted past its
 * last point would have to be taken back (issue #67). A stylus without pressure always gets 1.
 */
fun StrokeRecorder.predictionShare(): Float {
    val last = size - 1
    if (last < 0) return 1f
    var highest = 0f
    var index = last
    while (index >= 0 && t(last) - t(index) <= LIFT_WINDOW_MS) {
        highest = maxOf(highest, pressure(index))
        index--
    }
    if (highest == 0f) return 1f
    val share =
        (pressure(last) / highest - LEAVING_PRESSURE) / (WRITING_PRESSURE - LEAVING_PRESSURE)
    return share.coerceIn(0f, 1f)
}
