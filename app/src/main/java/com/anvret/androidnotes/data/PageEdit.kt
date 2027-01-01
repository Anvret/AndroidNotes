package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID

/**
 * A page action that was done: the page [before] and [after] it. A page that the action created is
 * deleted in [before]. Undo is [NotebookRepository.applyPageEdit] with [reversed], redo is the same
 * with the edit itself, as many times as needed: the page keeps its ID.
 */
data class PageEdit(val before: Page, val after: Page) : Edit {
    override val pageId: UUID
        get() = after.id

    override fun reversed() = PageEdit(before = after, after = before)

    /** Gives [page] the fields that this edit changes, and leaves the others as they are now. */
    internal fun applyTo(page: Page, now: Long): Page {
        fun <T> choose(field: (Page) -> T): T =
            field(if (field(before) == field(after)) page else after)
        val isDeleted = choose { it.deletedAt != null }
        return page.copy(
            orderKey = choose { it.orderKey },
            format = choose { it.format },
            orientation = choose { it.orientation },
            size = choose { it.size },
            background = choose { it.background },
            deletedAt = if (isDeleted) page.deletedAt ?: now else null,
        )
    }
}

/** A page action that was refused. Nothing changed. */
class PageActionException(val reason: Reason) : IOException("Page action refused: $reason") {
    enum class Reason {
        /** The notebook does not exist or is in the trash. */
        NOTEBOOK_MISSING,
        /** The page does not exist or is deleted. */
        PAGE_MISSING,
        /** The format cannot change any more. */
        PAGE_HAS_INK,
        /** The page was imported: its size and what is under the ink cannot change. */
        PAGE_IMPORTED,
        /** The page is read-only, so a copy could miss some of its strokes. */
        PAGE_READ_ONLY,
    }
}

/** Returns a key right after [key], or before all of these keys if it is null. */
internal fun List<FractionalIndex>.keyAfter(key: FractionalIndex?): FractionalIndex =
    FractionalIndex.between(key, filter { key == null || it > key }.minOrNull())

/** Returns a key right before [key], or after all of these keys if it is null. */
internal fun List<FractionalIndex>.keyBefore(key: FractionalIndex?): FractionalIndex =
    FractionalIndex.between(filter { key == null || it < key }.maxOrNull(), key)

/** Returns [key], or a key right after it if another page took it since. */
internal fun List<FractionalIndex>.freeKeyFrom(key: FractionalIndex): FractionalIndex =
    if (key in this) keyAfter(key) else key
