package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.data.PageActionException
import com.anvret.androidnotes.data.PageActionException.Reason
import com.anvret.androidnotes.model.Page
import java.io.IOException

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
)

/** Why a page action failed. */
enum class PageError {
    HAS_INK,
    MISSING,
    READ_ONLY,
    STORAGE,
}

internal fun IOException.toPageError(): PageError =
    when ((this as? PageActionException)?.reason) {
        Reason.PAGE_HAS_INK -> PageError.HAS_INK
        Reason.PAGE_MISSING,
        Reason.NOTEBOOK_MISSING -> PageError.MISSING
        Reason.PAGE_READ_ONLY -> PageError.READ_ONLY
        null -> PageError.STORAGE
    }
