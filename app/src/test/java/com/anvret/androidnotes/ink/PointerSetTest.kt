package com.anvret.androidnotes.ink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerSetTest {
    private val pointers = PointerSet()

    @Test
    fun `a removed pointer leaves the others`() {
        pointers.add(0)
        pointers.add(31)

        assertTrue(pointers.remove(31))
        assertFalse(pointers.remove(31))
        assertFalse(31 in pointers)
        assertTrue(0 in pointers)
    }
}
