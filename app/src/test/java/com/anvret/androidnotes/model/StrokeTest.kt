package com.anvret.androidnotes.model

import com.anvret.androidnotes.model.StrokeTool.HIGHLIGHTER
import com.anvret.androidnotes.model.StrokeTool.PEN
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class StrokeTest {
    @Test
    fun `strokes sort by layer then order key then id`() {
        val sorted =
            listOf(
                stroke(HIGHLIGHTER, "a1", LOW_ID),
                stroke(HIGHLIGHTER, "a2", LOW_ID),
                stroke(PEN, "Zz", HIGH_ID),
                stroke(PEN, "a0", LOW_ID),
                // The highest bit is set: a signed comparison would put it first.
                stroke(PEN, "a0", HIGH_ID),
                stroke(PEN, "a0V", LOW_ID),
            )

        assertEquals(sorted, sorted.reversed().sortedWith(Stroke.DRAWING_ORDER))
    }

    @Test
    fun `deleting then restoring keeps the ink and uses the clock`() {
        val stroke = stroke(PEN, "a0", LOW_ID)

        val deleted = stroke.withDeletedAt(2_000, now = 2_000)
        val restored = deleted.withDeletedAt(null, now = 3_000)

        assertEquals(stroke.copy(deletedAt = 2_000, updatedAt = 2_000), deleted)
        assertEquals(stroke.copy(updatedAt = 3_000), restored)
    }

    @Test
    fun `updatedAt increases even when the clock went back`() {
        val deleted = stroke(PEN, "a0", LOW_ID).withDeletedAt(500, now = 500)

        assertEquals(1_001, deleted.updatedAt)
    }

    private fun stroke(tool: StrokeTool, orderKey: String, id: UUID) =
        Stroke(
            id = id,
            deviceId = LOW_ID,
            createdAt = 1_000,
            updatedAt = 1_000,
            deletedAt = null,
            orderKey = FractionalIndex(orderKey),
            tool = tool,
            brushVersion = 1,
            color = 0xFF000000.toInt(),
            width = 500,
            points = StrokePoints(intArrayOf(1), intArrayOf(2), intArrayOf(0)),
        )

    private companion object {
        val LOW_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val HIGH_ID: UUID = UUID.fromString("f0000000-0000-4000-8000-000000000001")
    }
}
