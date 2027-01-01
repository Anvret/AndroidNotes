package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import java.util.UUID

/**
 * The page rows that merges wrote and that are not on screen yet, to tell them from what the user
 * does: only they wait for the end of a touch. Main thread only.
 */
class MergedPages {
    /** By page ID, in the order of the writes. */
    private val rows = HashMap<UUID, List<Page>>()

    /** To call before [page] is written: the page list can follow at once. */
    fun expect(page: Page) {
        rows[page.id] = rows[page.id].orEmpty() + page
    }

    /**
     * The list [latest] without what the merges changed since [shown]. Returns [latest] itself if
     * there is no such thing.
     */
    fun removeFrom(latest: List<Page>, shown: List<Page>): List<Page> {
        if (latest.none(::isMerged)) return latest
        val shownById = shown.associateBy { it.id }
        return latest
            .mapNotNull { if (isMerged(it)) shownById[it.id] else it }
            .sortedBy { it.orderKey }
    }

    /** These rows, and the older ones, do not have to wait any more. */
    fun onShown(pages: List<Page>) {
        if (rows.isEmpty()) return
        for (page in pages) {
            val expected = rows[page.id] ?: continue
            val left = expected.drop(expected.indexOf(page) + 1)
            if (left.isEmpty()) rows -= page.id else rows[page.id] = left
        }
    }

    private fun isMerged(page: Page) = rows[page.id]?.contains(page) == true
}
