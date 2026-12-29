package com.anvret.androidnotes.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FractionalIndexTest {
    @Test
    fun `a key is generated before, after and between two keys`() {
        assertEquals("a0", between(null, null))
        assertEquals("a1", between("a0", null))
        assertEquals("Zz", between(null, "a0"))
        assertEquals("a1", between("a0", "a2"))
        assertEquals("a0V", between("a0", "a1"))
        assertEquals("a0", between(null, "a0V"))
    }

    @Test
    fun `the integer part changes size when it is full`() {
        assertEquals("b00", between("az", null))
        assertEquals("a0", between("Zz", null))
        assertEquals("Z0", between("Yzz", null))
        assertEquals("az", between(null, "b00"))
        assertEquals("Yzz", between(null, "Z0"))
        assertEquals("b10", between("b0z", null))
        assertEquals("b0z", between(null, "b10"))
    }

    @Test
    fun `there is still room at both ends of the range`() {
        val highest = "z" + "z".repeat(26)
        val lowest = "A" + "0".repeat(26)

        assertEquals(highest + "V", between(highest, null))
        assertEquals(lowest + "G", between(null, lowest + "V"))
    }

    @Test
    fun `adding 2,000 keys at either end stays in order and short`() {
        assertInsertions(count = 2_000, maxLength = 3) { it.size }
        assertInsertions(count = 2_000, maxLength = 3) { 0 }
    }

    @Test
    fun `1,000 insertions right after the same key stay in order`() {
        assertInsertions(count = 1_000) { minOf(1, it.size) }
    }

    @Test
    fun `1,000 insertions right before the same key stay in order`() {
        assertInsertions(count = 1_000) { maxOf(0, it.size - 1) }
    }

    @Test
    fun `insertions at random places stay in order`() {
        val random = Random(3)
        assertInsertions(count = 5_000) { random.nextInt(it.size + 1) }
    }

    @Test
    fun `neighbors that are equal or reversed are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { between("a1", "a1") }
        assertThrows(IllegalArgumentException::class.java) { between("a2", "a1") }
    }

    @Test
    fun `invalid keys are rejected`() {
        val invalid = listOf("", "0", "a", "b0", "a-", "aé", "a00", "a0V0", "A" + "0".repeat(26))
        for (key in invalid) {
            assertThrows(key, IllegalArgumentException::class.java) { FractionalIndex(key) }
        }
    }

    private fun between(before: String?, after: String?): String =
        FractionalIndex.between(before?.let(::FractionalIndex), after?.let(::FractionalIndex)).value

    /** Inserts [count] keys, each at the place given by [position], and checks their order. */
    private fun assertInsertions(
        count: Int,
        maxLength: Int = Int.MAX_VALUE,
        position: (List<FractionalIndex>) -> Int,
    ) {
        val keys = mutableListOf<FractionalIndex>()
        repeat(count) {
            val index = position(keys)
            keys.add(
                index,
                FractionalIndex.between(keys.getOrNull(index - 1), keys.getOrNull(index)),
            )
        }
        assertTrue(keys.zipWithNext().all { (a, b) -> a < b })
        assertTrue(keys.all { it.value.length <= maxLength })
    }
}
