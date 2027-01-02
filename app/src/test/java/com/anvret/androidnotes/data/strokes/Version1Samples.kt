package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID

/**
 * What version 1 of the app was asked to save in the files of `resources/page-v1`, and the strokes
 * it must give back. The README there says how they were made. Never change either of them.
 */
internal class Version1Sample(
    /** The name of the files, without the extension. */
    val name: String,
    /** Merged into the page file. */
    val compacted: List<StrokeEdit>,
    /** Left in the journal. */
    val journal: List<StrokeEdit>,
    /** In drawing order, written by hand: not computed from the edits. */
    val strokes: List<Stroke>,
)

private val pen = sampleStroke(1, "a0", StrokeTool.PEN, wave(300))
private val highlighter =
    sampleStroke(2, "a1", StrokeTool.HIGHLIGHTER, wave(40, hasStylusValues = false))
        .copy(color = 0xFFFFEE00.toInt(), width = 8_000)
private val dot = sampleStroke(3, "a2", StrokeTool.PEN, wave(1)).copy(color = 0xFF3344DD.toInt())
private val laterBrush =
    sampleStroke(4, "a0V", StrokeTool.HIGHLIGHTER, wave(20)).copy(brushVersion = 7)
private val pressureOnly =
    sampleStroke(
        5,
        "Zz",
        StrokeTool.PEN,
        StrokePoints(
            intArrayOf(1, 2, 3),
            intArrayOf(3, 2, 1),
            intArrayOf(0, 4, 8),
            pressure = floatArrayOf(0f, 0.5f, 1f),
        ),
    )

private val erasedPen = pen.copy(deletedAt = 5_000, updatedAt = 5_000)
private val restoredHighlighter = highlighter.copy(deletedAt = null, updatedAt = 6_000)
private val erasedDot = dot.copy(deletedAt = 7_000, updatedAt = 7_000)

private val extremes =
    listOf(
        sampleStroke(
                20,
                "A00000000000000000000000001",
                StrokeTool.HIGHLIGHTER,
                StrokePoints(
                    intArrayOf(Int.MIN_VALUE, Int.MAX_VALUE, 0, -1, Int.MIN_VALUE),
                    intArrayOf(Int.MAX_VALUE, Int.MIN_VALUE, 0, 1, Int.MAX_VALUE),
                    intArrayOf(0, Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, -1),
                    pressure = floatArrayOf(-0f, Float.MIN_VALUE, Float.MAX_VALUE, Float.NaN, 1f),
                    tilt =
                        floatArrayOf(
                            Float.POSITIVE_INFINITY,
                            Float.NEGATIVE_INFINITY,
                            0f,
                            1f / 3,
                            -1f,
                        ),
                    orientation = floatArrayOf(6.2831855f, 3.1415927f, 0f, -3.14f, 1e-30f),
                ),
            )
            .copy(
                createdAt = Long.MIN_VALUE,
                updatedAt = Long.MAX_VALUE,
                deletedAt = Long.MAX_VALUE,
                brushVersion = Int.MAX_VALUE,
                color = -1,
                width = Int.MAX_VALUE,
            ),
        // No points at all, and only zeros: protobuf writes nothing for these fields.
        sampleStroke(21, "a0", StrokeTool.PEN, StrokePoints(IntArray(0), IntArray(0), IntArray(0)))
            .copy(
                id = UUID(0, 0),
                deviceId = UUID(0, 0),
                createdAt = 0,
                updatedAt = 0,
                deletedAt = 0,
                brushVersion = 0,
                color = 0,
                width = 0,
            ),
        sampleStroke(22, "a0", StrokeTool.PEN, wave(2)).copy(id = UUID(-1, -1), width = 1),
        sampleStroke(23, "a0" + "z".repeat(300) + "V", StrokeTool.PEN, wave(5_000)),
    )

internal val VERSION_1_SAMPLES =
    listOf(
        Version1Sample(
            "compacted",
            compacted =
                listOf(
                    StrokeEdit(added = listOf(pen)),
                    StrokeEdit(added = listOf(highlighter)),
                    StrokeEdit(added = listOf(dot, laterBrush, pressureOnly)),
                    erase(erasedPen, highlighter.copy(deletedAt = 5_000, updatedAt = 5_000)),
                    erase(restoredHighlighter),
                ),
            journal = emptyList(),
            strokes = listOf(laterBrush, restoredHighlighter, pressureOnly, erasedPen, dot),
        ),
        Version1Sample(
            "extremes",
            compacted = listOf(StrokeEdit(added = extremes)),
            journal = emptyList(),
            strokes = extremes,
        ),
        Version1Sample(
            "journal-only",
            compacted = emptyList(),
            journal =
                listOf(
                    StrokeEdit(added = listOf(pen)),
                    StrokeEdit(added = listOf(highlighter, dot)),
                    // A lasso move: strokes deleted and others added in one record.
                    StrokeEdit(
                        added = listOf(pressureOnly),
                        deletionChanges = listOf(DeletionChange(erasedPen)),
                    ),
                ),
            strokes = listOf(highlighter, pressureOnly, erasedPen, dot),
        ),
        Version1Sample(
            "both",
            compacted = listOf(StrokeEdit(added = listOf(pen, highlighter, dot))),
            journal =
                listOf(
                    erase(erasedPen, erasedDot),
                    StrokeEdit(added = listOf(laterBrush)),
                    erase(restoredHighlighter),
                ),
            strokes = listOf(laterBrush, restoredHighlighter, erasedPen, erasedDot),
        ),
        // A crash between the new page file and the end of the journal: the edits are in both.
        Version1Sample(
            "interrupted-compaction",
            compacted = listOf(StrokeEdit(added = listOf(pen, dot)), erase(erasedPen)),
            journal = listOf(StrokeEdit(added = listOf(pen, dot)), erase(erasedPen)),
            strokes = listOf(erasedPen, dot),
        ),
        // The last record, which added the dot, is cut in the middle.
        Version1Sample(
            "truncated",
            compacted = listOf(StrokeEdit(added = listOf(highlighter))),
            journal = listOf(StrokeEdit(added = listOf(pen)), erase(erasedPen)),
            strokes = listOf(highlighter, erasedPen),
        ),
    )

/** The edit cut in the "truncated" sample. */
internal val TRUNCATED_EDIT = StrokeEdit(added = listOf(dot))

private fun erase(vararg strokes: Stroke) =
    StrokeEdit(deletionChanges = strokes.map { DeletionChange(it) })

private fun sampleStroke(number: Long, orderKey: String, tool: StrokeTool, points: StrokePoints) =
    Stroke(
        id = UUID(0x4000, number),
        deviceId = UUID(0x4001, 1),
        createdAt = 1_798_675_200_000,
        updatedAt = 1_000 + number,
        deletedAt = null,
        orderKey = FractionalIndex(orderKey),
        tool = tool,
        brushVersion = 1,
        color = 0xFF000000.toInt(),
        width = 500,
        points = points,
    )

private fun wave(size: Int, hasStylusValues: Boolean = true): StrokePoints {
    fun values(scale: Float) = if (hasStylusValues) FloatArray(size) { it % 100 * scale } else null
    return StrokePoints(
        x = IntArray(size) { 20_000 + 137 * it },
        y = IntArray(size) { 50_000 + 900 * (it % 7) - 31 * it },
        t = IntArray(size) { 4 * it + it % 3 },
        pressure = values(0.01f),
        tilt = values(0.0157f),
        orientation = values(0.0628f),
    )
}
