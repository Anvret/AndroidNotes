package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.StrokeEdit
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalTest {
    private val edits = List(3) { StrokeEdit(added = listOf(stroke(it))) }
    private val bytes = encodeRecords(edits)
    private val firstLength = encodeRecords(edits.take(1)).size
    private val lastStart = encodeRecords(edits.take(2)).size

    @Test
    fun `a last record cut anywhere is incomplete, not corrupted`() {
        for (size in lastStart + 1 until bytes.size) {
            assertDamage(bytes.copyOf(size), validEdits = 2, isCorrupted = false)
        }
    }

    @Test
    fun `any changed byte is detected`() {
        for (position in firstLength until lastStart) {
            val damaged = bytes.copyOf().also { it[position] = (it[position] + 1).toByte() }

            assertDamage(damaged, validEdits = 1, isCorrupted = true)
        }
    }

    @Test
    fun `zeros at the end are damage, not empty edits`() {
        assertDamage(bytes + ByteArray(100), validEdits = 3, isCorrupted = true)
    }

    @Test
    fun `a damaged length does not hide the records that follow`() {
        val damaged = bytes.copyOf()
        ByteBuffer.wrap(damaged).putInt(firstLength, Int.MAX_VALUE)

        assertDamage(damaged, validEdits = 1, isCorrupted = true)
    }

    private fun assertDamage(damaged: ByteArray, validEdits: Int, isCorrupted: Boolean) {
        val journal = decodeJournal(damaged)

        assertEquals(edits.take(validEdits), journal.edits)
        assertEquals(encodeRecords(journal.edits).size.toLong(), journal.validLength)
        assertEquals(isCorrupted, journal.isCorrupted)
        assertFalse(journal.isNewer)
        assertTrue(journal.validLength < damaged.size)
    }
}
