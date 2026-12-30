package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.model.Page
import java.util.UUID

/** The thumbnail view of the pages. */
data class PageOverviewUiState(
    /** In the order chosen by the user, even while it is being saved. */
    val pages: List<Page>,
    /** The page being read. Null if there is none. */
    val currentPageId: UUID?,
)

/** A move shown before the repository gives it back. */
internal class PendingMove(private val pageId: UUID, private val afterPageId: UUID?) {
    /** The `updatedAt` of the page once it is moved. Null while the move is being saved. */
    var savedAt: Long? = null

    fun applyTo(pages: List<Page>): List<Page> = pages.withPageAfter(pageId, afterPageId)

    /** Whether [pages], read from the repository, already count this move. */
    fun isIn(pages: List<Page>): Boolean {
        val savedAt = savedAt ?: return false
        val page = pages.find { it.id == pageId } ?: return true
        return page.updatedAt >= savedAt
    }
}
