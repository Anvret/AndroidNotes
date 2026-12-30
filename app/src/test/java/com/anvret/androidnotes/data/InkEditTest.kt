package com.anvret.androidnotes.data

import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkEditTest {
    private val kept = stroke(0)
    private val erased = stroke(1).withDeletedAt(2_000, now = 2_000)
    private val drawn = stroke(2)
    private val strokes = listOf(kept, erased, drawn)
    private val edit = InkEdit(PAGE, added = listOf(drawn.id), deleted = listOf(erased.id))

    @Test
    fun `undo deletes what was drawn and restores what was erased`() {
        val expected =
            StrokeEdit(
                deletionChanges =
                    listOf(
                        DeletionChange(erased.id, deletedAt = null, updatedAt = 3_000),
                        DeletionChange(drawn.id, deletedAt = 3_000, updatedAt = 3_000),
                    ),
            )
        assertEquals(expected, edit.reversed().toStrokeEdit(strokes, now = 3_000))
        assertEquals(edit, edit.reversed().reversed())
    }

    @Test
    fun `the dates of the strokes increase even if the clock went back`() {
        val changes = edit.reversed().toStrokeEdit(strokes, now = 10).deletionChanges
        assertEquals(listOf(2_001L, 1_001L), changes.map { it.updatedAt })
    }

    @Test
    fun `strokes already as they should be do not change`() {
        assertTrue(edit.toStrokeEdit(strokes, now = 3_000).isEmpty)
        assertTrue(edit.toStrokeEdit(emptyList(), now = 3_000).isEmpty)
    }
}
