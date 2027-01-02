package com.anvret.androidnotes.ui.notebook

import com.anvret.androidnotes.data.ImageImportException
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
    val hasLockedImages: Boolean = false,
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

/** The open menu of an image. */
data class ImageMenuUiState(
    val pageId: UUID,
    val imageId: UUID,
    /** Where the finger pressed, in pixels of the canvas. */
    val xPx: Float,
    val yPx: Float,
    /** False if it is already above all the others, or below them. */
    val canBringForward: Boolean,
    val canSendBackward: Boolean,
)

/** Something done to the images with the fingers, until the user ends it. */
enum class ImageMode {
    /** Choosing which part of the selected image to keep. */
    CROP,
    /** Choosing which locked images of a page to unlock. */
    UNLOCK,
}

/** Why a page action, or the import of an image, failed. */
enum class PageError {
    HAS_INK,
    IMPORTED,
    MISSING,
    READ_ONLY,
    /** The stylus landed on a read-only page. */
    NOT_WRITABLE,
    STORAGE,
    IMAGE_UNSUPPORTED,
    IMAGE_DAMAGED,
    IMAGE_TOO_LARGE,
    IMAGE_UNREADABLE,
    IMAGE_STORAGE,
    /** No app of the device can choose an image. */
    NO_IMAGE_PICKER,
}

/** The message of an import that failed. The page can be the problem too. */
internal fun IOException.toImageError(): PageError =
    when ((this as? ImageImportException)?.reason) {
        ImageImportException.Reason.UNSUPPORTED -> PageError.IMAGE_UNSUPPORTED
        ImageImportException.Reason.DAMAGED -> PageError.IMAGE_DAMAGED
        ImageImportException.Reason.TOO_LARGE -> PageError.IMAGE_TOO_LARGE
        ImageImportException.Reason.UNREADABLE -> PageError.IMAGE_UNREADABLE
        null -> toPageError().takeIf { it != PageError.STORAGE } ?: PageError.IMAGE_STORAGE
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
