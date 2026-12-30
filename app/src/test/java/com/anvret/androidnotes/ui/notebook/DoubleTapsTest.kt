package com.anvret.androidnotes.ui.notebook

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DoubleTapsTest {
    private val taps = DoubleTaps(timeoutMillis = 300, slop = 20f)
    private val place = Offset(100f, 50f)
    private var opened = 0

    private fun tapAt(place: Offset, time: Long) {
        taps.onDown(place, time)
        taps.onTap(time + 50) { opened++ }
    }

    @Test
    fun `a second tap close enough and soon enough is found`() {
        tapAt(place, 1_000)
        taps.onDown(place + Offset(10f, 10f), 1_350)?.invoke()

        assertEquals(1, opened)
    }

    @Test
    fun `a tap too late or on the next button is a first tap`() {
        tapAt(place, 1_000)
        assertNull(taps.onDown(place, 1_351))

        tapAt(place, 2_000)
        assertNull(taps.onDown(place + Offset(46f, 0f), 2_100))
    }

    @Test
    fun `a third tap does not open again`() {
        tapAt(place, 1_000)
        taps.onDown(place, 1_100)

        assertNull(taps.onDown(place, 1_200))
    }

    @Test
    fun `a touch that is not on a button is not a first tap`() {
        assertNull(taps.onDown(place, 1_000))
        assertNull(taps.onDown(place, 1_100))
    }
}
