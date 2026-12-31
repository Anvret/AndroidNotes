package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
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
