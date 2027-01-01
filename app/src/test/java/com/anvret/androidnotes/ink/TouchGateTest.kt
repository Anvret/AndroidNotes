package com.anvret.androidnotes.ink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchGateTest {
    private val gate = TouchGate()

    @Test
    fun `once closed, the rest of the touch is stopped, a pen that joins the palm included`() {
        assertTrue(gate.lets(isFirstDown = true))
        assertTrue(gate.lets(isFirstDown = false))
        gate.close()
        repeat(3) { assertFalse(gate.lets(isFirstDown = false)) }
    }

    @Test
    fun `a new touch opens it again`() {
        gate.close()
        assertTrue(gate.lets(isFirstDown = true))
        assertTrue(gate.lets(isFirstDown = false))
    }
}
