package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import kotlin.math.hypot

/** The longest dot, accent or cedilla, along its line. The smallest letters are longer. */
private const val MARK_MM = 4.0

/** How far a mark can be from its letter. Only a limit: the closest letter decides. */
private const val REACH_MM = 6.0

/** Points closer than this to the last one say more about the hand than about the stroke. */
private const val STEP_MM = 0.3

/**
 * The dots, accents and periods left alone by the erasure of the strokes [erasedIds]: those whose
 * closest letter goes away. A mark beside another word is closer to it, and stays. On a worker.
 *
 * @param ignoredId the scribble, which is no letter
 */
fun findOrphanMarks(ink: PageInk, erasedIds: Set<UUID>, ignoredId: UUID): Set<UUID> {
    val written =
        ink.strokes.filter {
            val stroke = it.stroke
            stroke.deletedAt == null && stroke.tool == StrokeTool.PEN && stroke.id != ignoredId
        }
    val erased = written.filter { it.stroke.id in erasedIds }
    val marks = written.filter { mark ->
        mark.stroke.id !in erasedIds &&
            erased.any { it.isWithinReach(mark) } &&
            isMark(mark.stroke.points)
    }
    return marks
        .filter { mark ->
            val letters = written.filter { it.isWithinReach(mark) && !isMark(it.stroke.points) }
            val closest = letters.minByOrNull { distance(mark.stroke, it.stroke) }
            closest != null &&
                closest.stroke.id in erasedIds &&
                distance(mark.stroke, closest.stroke) <= REACH_MM
        }
        .mapTo(HashSet()) { it.stroke.id }
}

private fun PageStroke.isWithinReach(mark: PageStroke): Boolean {
    val box = mark.shape.bounds
    val reach = REACH_MM.toFloat()
    return shape.bounds.intersects(
        box.left - reach,
        box.top - reach,
        box.right + reach,
        box.bottom + reach,
    )
}

private fun isMark(points: StrokePoints): Boolean {
    if (points.size == 0) return false
    var length = 0.0
    var from = 0
    for (index in 1 until points.size) {
        val step = hypot(points.xMm(index) - points.xMm(from), points.yMm(index) - points.yMm(from))
        if (step < STEP_MM) continue
        length += step
        if (length > MARK_MM) return false
        from = index
    }
    return true
}

/** From the middle point of a mark to the line of a letter, in millimeters. */
private fun distance(mark: Stroke, letter: Stroke): Double {
    val x = mark.points.xMm(mark.points.size / 2)
    val y = mark.points.yMm(mark.points.size / 2)
    val points = letter.points
    return (0 until points.size).minOf { index ->
        val from = maxOf(0, index - 1)
        pointDistance(
            x,
            y,
            points.xMm(from),
            points.yMm(from),
            points.xMm(index),
            points.yMm(index),
        )
    }
}

private fun StrokePoints.xMm(index: Int) = x(index) / MICROMETERS_PER_MM.toDouble()

private fun StrokePoints.yMm(index: Int) = y(index) / MICROMETERS_PER_MM.toDouble()
