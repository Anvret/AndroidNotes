package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The picture of a page is the text of its ID. */
class FakeThumbnailRepository : ThumbnailRepository {
    override fun thumbnail(page: Page): Flow<ByteArray> =
        flowOf(page.id.toString().encodeToByteArray())
}
