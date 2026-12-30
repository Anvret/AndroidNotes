package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The picture of a page is the text of its ID, then "dark" in this theme. */
class FakeThumbnailRepository : ThumbnailRepository {
    override fun thumbnail(page: Page, theme: PageTheme): Flow<ByteArray> =
        flowOf(
            (if (theme == PageTheme.DARK) "${page.id} dark" else "${page.id}").encodeToByteArray(),
        )
}
