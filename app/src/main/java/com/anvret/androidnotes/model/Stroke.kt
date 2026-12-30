package com.anvret.androidnotes.model

import java.util.UUID

/** The tools that leave ink. */
enum class StrokeTool {
    PEN,
    HIGHLIGHTER,
}

/**
 * One pen-down to pen-up line. Its ink never changes (ADR 0001): only [deletedAt] does, through
 * [withDeletedAt]. Timestamps are epoch milliseconds.
 */
data class Stroke(
    val id: UUID,
    val deviceId: UUID,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    /** The place of the stroke in its layer. */
    val orderKey: FractionalIndex,
    val tool: StrokeTool,
    /** The version of the brush look, so that old strokes keep theirs. */
    val brushVersion: Int,
    /** The real ARGB color, never the dark mode one. */
    val color: Int,
    /** In micrometers. */
    val width: Int,
    val points: StrokePoints,
) {
    /**
     * Sets or clears the tombstone. [updatedAt] always increases, even if the clock went back,
     * because the newest one wins when two versions of a stroke are merged.
     */
    fun withDeletedAt(deletedAt: Long?, now: Long): Stroke =
        copy(deletedAt = deletedAt, updatedAt = maxOf(now, updatedAt + 1))

    companion object {
        /** From the bottom to the top: highlighter then pen, each by [orderKey] then [id]. */
        val DRAWING_ORDER: Comparator<Stroke> =
            compareBy<Stroke> { it.tool != StrokeTool.HIGHLIGHTER }
                .thenBy { it.orderKey }
                // UUID.compareTo is signed; this is the order of the bytes and of the text form.
                .thenBy { it.id.mostSignificantBits.toULong() }
                .thenBy { it.id.leastSignificantBits.toULong() }
    }
}
