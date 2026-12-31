package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Test

class PredictionShareTest {
    @Test
    fun `steady writing keeps the whole prediction`() {
        assertEquals(1f, shareAfter(0.5f, 0.52f, 0.47f, 0.5f, 0.44f), 0f)
    }

    @Test
    fun `the start of a stroke keeps the whole prediction`() {
        assertEquals(1f, shareAfter(), 0f)
        assertEquals(1f, shareAfter(0.05f), 0f)
        assertEquals(1f, shareAfter(0.05f, 0.2f, 0.5f), 0f)
    }

    @Test
    fun `a quick drop shortens it, then removes it`() {
        assertEquals(0.5f, shareAfter(0.5f, 0.5f, 0.3f), 0.001f)
        assertEquals(0f, shareAfter(0.5f, 0.5f, 0.3f, 0.2f), 0.001f)
        assertEquals(0f, shareAfter(0.5f, 0.5f, 0f), 0f)
    }

    @Test
    fun `a light hand is treated like a heavy one`() {
        assertEquals(0.5f, shareAfter(0.1f, 0.1f, 0.06f), 0.001f)
    }

    @Test
    fun `a slow drop keeps the whole prediction`() {
        // From 0.6 to 0.3 in 300 ms: the hand gets lighter, it does not leave.
        assertEquals(1f, shareAfter(*FloatArray(76) { 0.6f - it * 0.004f }), 0f)
    }

    @Test
    fun `it comes back when the stylus presses again`() {
        assertEquals(1f, shareAfter(0.5f, 0.2f, 0.5f), 0f)
    }

    @Test
    fun `a stylus without pressure keeps the whole prediction`() {
        assertEquals(1f, shareAfter(0f, 0f, 0f), 0f)
        assertEquals(1f, shareAfter(1f, 1f, 1f), 0f)
    }

    /** One point every 4 ms. */
    private fun shareAfter(vararg pressures: Float): Float {
        val recorder = StrokeRecorder().apply { start(0f, 0f, 10.0, 0) }
        pressures.forEachIndexed { index, pressure ->
            recorder.add(index.toFloat(), 0f, index * 4L, pressure, 0f, 0f)
        }
        return recorder.predictionShare()
    }
}
