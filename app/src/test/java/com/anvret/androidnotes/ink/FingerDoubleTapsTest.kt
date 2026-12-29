package com.anvret.androidnotes.ink

import org.junit.Assert.assertEquals
import org.junit.Test

class FingerDoubleTapsTest {
    private val taps = FingerDoubleTaps(touchSlopPx = 10f, timeoutMs = 300)

    @Test
    fun `two taps with two or three fingers make a double tap`() {
        assertEquals(0, tap(fingers = 2, atMs = 1_000))
        assertEquals(2, tap(fingers = 2, atMs = 1_200))

        assertEquals(0, tap(fingers = 3, atMs = 5_000))
        assertEquals(3, tap(fingers = 3, atMs = 5_200))
    }

    @Test
    fun `each double tap needs two new taps`() {
        val results = List(6) { tap(fingers = 2, atMs = 1_000L + it * 200) }
        assertEquals(listOf(0, 2, 0, 2, 0, 2), results)
    }

    @Test
    fun `other numbers of fingers do nothing`() {
        for (fingers in listOf(1, 4)) {
            tap(fingers, atMs = 1_000)
            assertEquals(0, tap(fingers, atMs = 1_200))
        }
    }

    @Test
    fun `both taps need the same number of fingers`() {
        tap(fingers = 2, atMs = 1_000)
        assertEquals(0, tap(fingers = 3, atMs = 1_200))
        assertEquals(3, tap(fingers = 3, atMs = 1_400))
    }

    @Test
    fun `a slow second tap is a first one`() {
        tap(fingers = 2, atMs = 1_000)
        // The first one ended at 1 050.
        assertEquals(0, tap(fingers = 2, atMs = 1_351))
        assertEquals(2, tap(fingers = 2, atMs = 1_600))
    }

    @Test
    fun `fingers that stay down do not tap`() {
        tap(fingers = 2, atMs = 1_000)
        assertEquals(0, tap(fingers = 2, atMs = 1_200, durationMs = 301))
        assertEquals(0, tap(fingers = 2, atMs = 1_600))
    }

    @Test
    fun `fingers may tremble, but one that moves is a scroll or a pinch`() {
        tap(fingers = 2, atMs = 1_000) { taps.move(1, 106f, 8f) }
        assertEquals(2, tap(fingers = 2, atMs = 1_200) { taps.move(0, 6f, 8f) })

        tap(fingers = 2, atMs = 5_000)
        val moved =
            tap(fingers = 2, atMs = 5_200) {
                taps.move(1, 111f, 0f)
                taps.move(1, 100f, 0f)
            }
        assertEquals(0, moved)
        assertEquals("the moved one is no first tap", 0, tap(fingers = 2, atMs = 5_400))
    }

    @Test
    fun `any other touch in between starts again`() {
        tap(fingers = 2, atMs = 1_000)
        // The stylus.
        taps.start(1_100)
        taps.cancel()
        assertEquals(0, taps.release(1_120))
        assertEquals(0, tap(fingers = 2, atMs = 1_200))
    }

    @Test
    fun `a finger that taps twice next to a resting one is not three fingers`() {
        repeat(2) {
            val startMs = 1_000L + it * 200
            taps.start(startMs)
            taps.land(0, 0f, 0f)
            taps.land(1, 100f, 0f)
            taps.lift()
            taps.land(1, 100f, 0f)
            taps.lift()
            assertEquals(0, taps.release(startMs + 50))
        }
    }

    /** The fingers land 100 px apart. Returns what the last one lifted gives. */
    private fun tap(
        fingers: Int,
        atMs: Long,
        durationMs: Long = 50,
        whileDown: () -> Unit = {},
    ): Int {
        taps.start(atMs)
        for (id in 0 until fingers) taps.land(id, id * 100f, 0f)
        whileDown()
        repeat(fingers - 1) { taps.lift() }
        return taps.release(atMs + durationMs)
    }
}
