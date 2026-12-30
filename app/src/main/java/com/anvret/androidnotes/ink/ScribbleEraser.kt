package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool

/**
 * Turns a scribble of the pen into an erasure of all the ink it touches. To call with each finished
 * stroke that did not follow the ruler, once it is saved: until the erasure is saved in turn, the
 * scribble is ordinary ink.
 *
 * Only the shape of the stroke is looked at on the main thread. What it touches, and whether it
 * goes over it ([Scribble.isOver]), is measured on a worker, so the next stroke never waits.
 *
 * @param newHitTest each scribble gets its own, because a worker uses it
 */
class ScribbleEraser(
    private val session: EditorSession,
    private val newHitTest: () -> StrokeHitTest,
) {
    /** Main thread. */
    fun onStrokeFinished(page: Page, scribble: PageStroke) {
        val stroke = scribble.stroke
        if (!session.scribbleToErase || stroke.tool != StrokeTool.PEN) return
        val shape = findScribble(stroke.points) ?: return
        session.ink.eraseScribble(page, stroke.id) { ink ->
            val touched = findTouched(page, scribble, ink)
            // All that it touches goes away, but only if it was really drawn over some of it.
            if (shape.isOver(touched)) {
                val ids = touched.mapTo(HashSet()) { it.id }
                ids + findOrphanMarks(ink, ids, ignoredId = stroke.id)
            } else {
                emptySet()
            }
        }
    }

    private fun findTouched(page: Page, scribble: PageStroke, ink: PageInk): List<Stroke> {
        val points = scribble.stroke.points
        val path = TipPath()
        path.start(scribble.stroke.width / MICROMETERS_PER_MM / 2)
        for (index in 0 until points.size) {
            path.add(points.x(index) / MICROMETERS_PER_MM, points.y(index) / MICROMETERS_PER_MM)
        }
        val touched = ArrayList<PageStroke>()
        path.findTouched(ink, page.size, newHitTest(), onlyTool = null, touched)
        return touched.map { it.stroke }.filter { it.id != scribble.stroke.id }
    }
}
