package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import kotlinx.coroutines.flow.Flow

/** Small pictures of the pages: background and strokes. */
interface ThumbnailRepository {
    /**
     * The picture of [page] in this [theme], as the bytes of a WebP image, then a new one each time
     * its ink changes. After a change of the background, the format or the theme, call again.
     *
     * Costs nothing until it is collected, and stops waiting for its turn when it is not collected
     * any more: collect it only while the picture is on screen. It never fails: a picture that
     * cannot be stored is still emitted.
     */
    fun thumbnail(page: Page, theme: PageTheme): Flow<ByteArray>
}
