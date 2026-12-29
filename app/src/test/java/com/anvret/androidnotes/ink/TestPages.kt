package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID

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
