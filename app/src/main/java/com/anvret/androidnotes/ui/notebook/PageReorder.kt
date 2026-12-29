package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.model.Page
import java.util.UUID
import kotlin.math.roundToInt

/** Moves a page to [index]. Returns this same list if the page is not in it, or already there. */
internal fun List<Page>.withPageAt(pageId: UUID, index: Int): List<Page> {
    val from = indexOfFirst { it.id == pageId }
    if (from < 0) return this
    val to = index.coerceIn(indices)
    if (to == from) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * Moves a page right after another, or to the start if [afterPageId] is null. Returns this same
 * list if one of them is not in it, or if the page is already there.
 */
internal fun List<Page>.withPageAfter(pageId: UUID, afterPageId: UUID?): List<Page> {
    val from = indexOfFirst { it.id == pageId }
    val after = if (afterPageId == null) -1 else indexOfFirst { it.id == afterPageId }
    if (from < 0 || after == from || (afterPageId != null && after < 0)) return this
    // Taking the page out shifts those that follow it.
    return withPageAt(pageId, if (from > after) after + 1 else after)
}

/** The page right before this one, or null if it is the first. */
internal fun List<Page>.pageBefore(pageId: UUID): UUID? =
    getOrNull(indexOfFirst { it.id == pageId } - 1)?.id

/**
 * The cells of a grid, all of the same size, in pixels. ([left], [top]) is the corner of the first
 * one, maybe far above the screen. The steps go from one cell to the next, gap included.
 */
internal class PageCells(
    private val columns: Int,
    private val left: Float,
    private val top: Float,
    private val stepX: Float,
    private val stepY: Float,
) {
    fun leftOf(index: Int): Float = left + index % columns * stepX

    fun topOf(index: Int): Float = top + index / columns * stepY

    /** The cell, among the first [count], that a thumbnail with its corner there covers most. */
    fun nearest(x: Float, y: Float, count: Int): Int {
        val column = ((x - left) / stepX).roundToInt().coerceIn(0, columns - 1)
        val row = ((y - top) / stepY).roundToInt().coerceAtLeast(0)
        return (row * columns + column).coerceIn(0, count - 1)
    }
}

/**
 * How fast to scroll while a thumbnail is held at [y], from -1 (full speed up) to 1 (full speed
 * down). It is 0 except within [zone] of an edge of the visible part, [start] to [end].
 */
internal fun autoScrollSpeed(y: Float, start: Float, end: Float, zone: Float): Float {
    val depth = minOf(zone, (end - start) / 2)
    if (depth <= 0f) return 0f
    return when {
        y < start + depth -> -((start + depth - y) / depth).coerceAtMost(1f)
        y > end - depth -> ((y - end + depth) / depth).coerceAtMost(1f)
        else -> 0f
    }
}
