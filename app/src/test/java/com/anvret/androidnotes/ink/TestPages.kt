package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.awt.geom.Line2D
import java.util.UUID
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
): EditorSession {
    val history = EditHistory()
    val ink =
        NotebookInk(
            strokes,
            CoroutineScope(Dispatchers.Unconfined),
            history,
            deviceId = { TEST_DEVICE_ID },
            now = now,
            computing = Dispatchers.Unconfined,
        )
    return EditorSession(ink, history)
}

/** Like [InkHitTest], but measures the lines between the points, without the native library. */
object PolylineHitTest : StrokeHitTest {
    override fun touches(
        shape: StrokeShape,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        radius: Float,
    ): Boolean {
        val points = shape.stroke.points
        val reach = radius + shape.stroke.width / 2_000.0
        val tip = Line2D.Float(fromX, fromY, toX, toY)
        return (1 until points.size).any {
            val line =
                Line2D.Float(
                    points.x(it - 1) / 1_000f,
                    points.y(it - 1) / 1_000f,
                    points.x(it) / 1_000f,
                    points.y(it) / 1_000f,
                )
            line.intersectsLine(tip) ||
                line.ptSegDist(tip.p1) <= reach ||
                line.ptSegDist(tip.p2) <= reach ||
                tip.ptSegDist(line.p1) <= reach ||
                tip.ptSegDist(line.p2) <= reach
        }
    }
}
