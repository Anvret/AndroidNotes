package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** [count] A4 pages of one notebook, in order. */
fun testPages(count: Int, notebookId: UUID = UUID.randomUUID()): List<Page> {
    var orderKey: FractionalIndex? = null
    return List(count) {
        val key = FractionalIndex.between(orderKey, null)
        orderKey = key
        Page(
            id = UUID.randomUUID(),
            notebookId = notebookId,
            orderKey = key,
            format = PageFormat.A4,
            orientation = PageOrientation.PORTRAIT,
            background = PageBackground.LINED,
            createdAt = 0,
            updatedAt = 0,
            deletedAt = null,
            deviceId = UUID.randomUUID(),
        )
    }
}

val TEST_DEVICE_ID: UUID = UUID.randomUUID()

/** A session on [strokes], whose coroutines run at once. */
fun testSession(
    strokes: StrokeRepository = FakeStrokeRepository(emptySet()),
    now: () -> Long = { 1_000 },
    computing: CoroutineDispatcher = Dispatchers.Unconfined,
): EditorSession {
    val history = EditHistory()
    val ink =
        NotebookInk(
            strokes,
            CoroutineScope(Dispatchers.Unconfined),
            history,
            deviceId = { TEST_DEVICE_ID },
            now = now,
            computing = computing,
        )
    return EditorSession(ink, history)
}

/** Like [InkHitTest], but measures the lines between the points, without the native library. */
object PolylineHitTest : StrokeHitTest {
    override fun touches(shape: StrokeShape, area: TipArea): Boolean {
        val points = shape.stroke.points
        val halfWidth = shape.stroke.width / 2_000.0
        val outline = Path2D.Float()
        outline.moveTo(area.x(0), area.y(0))
        for (index in 1 until area.size) outline.lineTo(area.x(index), area.y(index))
        outline.closePath()
        return (1 until points.size).any {
            val line =
                Line2D.Float(
                    points.x(it - 1) / 1_000f,
                    points.y(it - 1) / 1_000f,
                    points.x(it) / 1_000f,
                    points.y(it) / 1_000f,
                )
            outline.contains(line.p1) ||
                area.sides().any { side -> distance(side, line) <= halfWidth }
        }
    }

    private fun TipArea.sides() =
        List(size) {
            val next = (it + 1) % size
            Line2D.Float(x(it), y(it), x(next), y(next))
        }

    private fun distance(a: Line2D, b: Line2D): Double =
        if (a.intersectsLine(b)) 0.0
        else {
            minOf(
                minOf(a.ptSegDist(b.p1), a.ptSegDist(b.p2)),
                minOf(b.ptSegDist(a.p1), b.ptSegDist(a.p2)),
            )
        }
}
