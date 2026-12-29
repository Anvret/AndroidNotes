package com.anvret.androidnotes.prototype

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameStatsTest {
    private val stats = FrameStats()

    @Test
    fun `a skipped vsync lowers the frame rate`() {
        // Frames at 0, 10 and 30 ms: 2 intervals in 30 ms.
        for (millis in listOf(0L, 10L, 30L)) stats.add(millis * 1_000_000, 1, 2)

        assertEquals(66.7, stats.framesPerSecond, 0.1)
    }

    @Test
    fun `only frames over their deadline are late`() {
        stats.add(vsyncNanos = 0, durationNanos = 10, deadlineNanos = 10)
        stats.add(vsyncNanos = 20, durationNanos = 11, deadlineNanos = 10)

        assertEquals(1, stats.lateFrames)
        assertEquals(11, stats.worstNanos)
    }

    @Test
    fun `a single frame has no frame rate`() {
        stats.add(vsyncNanos = 5, durationNanos = 1, deadlineNanos = 2)

        assertEquals(0.0, stats.framesPerSecond, 0.0)
    }
}
