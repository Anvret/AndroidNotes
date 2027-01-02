package com.anvret.androidnotes.model

import java.util.UUID
import kotlin.math.roundToInt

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
    /**
     * From 0 (invisible) to [MAX_OPACITY], or null for the opacity of the [brushVersion], which is
     * the only one that version 1 of the app knew.
     */
    val opacity: Int? = null,
) {
    init {
        require(opacity == null || opacity in 0..MAX_OPACITY) { "Invalid opacity: $opacity" }
    }

    /**
     * Sets or clears the tombstone. [updatedAt] always increases, even if the clock went back,
     * because the newest one wins when two versions of a stroke are merged.
     */
    fun withDeletedAt(deletedAt: Long?, now: Long): Stroke =
        copy(deletedAt = deletedAt, updatedAt = maxOf(now, updatedAt + 1))

    /**
     * The same ink after [change], which is in micrometers. The width follows the size, unless
     * [keepsWidth]. The identity of the new stroke is still to be set.
     */
    fun changedBy(change: Similarity, keepsWidth: Boolean = false): Stroke =
        copy(
            points = points.changedBy(change),
            width =
                if (keepsWidth) width
                else (width * change.scale).roundToInt().coerceAtLeast(minOf(width, MIN_WIDTH)),
        )

    companion object {
        /**
         * In micrometers. No stroke is made thinner than this: it would hardly show, and its
         * rounded width would not come back to what it was.
         */
        const val MIN_WIDTH = 20

        const val MAX_OPACITY = 255

        /** From the bottom to the top: highlighter then pen, each by [orderKey] then [id]. */
        val DRAWING_ORDER: Comparator<Stroke> =
            compareBy<Stroke> { it.tool != StrokeTool.HIGHLIGHTER }
                .thenBy { it.orderKey }
                .thenBy(UUID_BYTE_ORDER) { it.id }
    }
}
