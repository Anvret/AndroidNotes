package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.data.PageActionException
import com.anvret.androidnotes.data.PageActionException.Reason
import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID

/** The open menu of a page. */
data class PageMenuUiState(
    val page: Page,
    /** The place of the page in the notebook, from 1. */
    val pageNumber: Int,
    /** Where the finger pressed, in pixels of the canvas. */
    val xPx: Float,
    val yPx: Float,
    /** False once the page has ink, and until that is known. */
    val canChangeFormat: Boolean = false,
    /** False for the only page of a notebook. */
    val canDelete: Boolean = true,
    /** Strokes were copied. */
    val canPaste: Boolean = false,
    /** Changes every time a menu is opened. */
    val openingId: UUID = UUID.randomUUID(),
) {
    /** The menu once the notebook has these [pages], or null if its page is gone. */
    fun follow(pages: List<Page>): PageMenuUiState? {
        val index = pages.indexOfFirst { it.id == page.id }
        if (index < 0) return null
        return copy(page = pages[index], pageNumber = index + 1, canDelete = pages.size > 1)
    }
}

/** Why a page action failed. */
enum class PageError {
    HAS_INK,
    IMPORTED,
    MISSING,
    READ_ONLY,
    /** The stylus landed on a read-only page. */
    NOT_WRITABLE,
    STORAGE,
}

internal fun IOException.toPageError(): PageError =
    when ((this as? PageActionException)?.reason) {
        Reason.PAGE_HAS_INK -> PageError.HAS_INK
        Reason.PAGE_IMPORTED -> PageError.IMPORTED
        Reason.PAGE_MISSING,
        Reason.NOTEBOOK_MISSING -> PageError.MISSING
        Reason.PAGE_READ_ONLY -> PageError.READ_ONLY
        null -> PageError.STORAGE
    }
