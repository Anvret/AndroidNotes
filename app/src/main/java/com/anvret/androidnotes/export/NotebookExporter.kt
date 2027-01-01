package com.anvret.androidnotes.export

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** Saves a file made out of a notebook, or of one of its pages. */
interface NotebookExporter {
    /**
     * Exports the page [pageId], or the whole notebook if it is null. The work is done while the
     * flow is collected, off the main thread: to cancel it, stop collecting. The last step is
     * [ExportStep.Done]. The pages are those of the notebook when the export starts.
     *
     * Fails with an [ExportException] when the export makes no sense, or another [IOException] when
     * the storage cannot be read or written. No file is left then.
     */
    fun export(notebookId: UUID, pageId: UUID? = null): Flow<ExportStep>
}

sealed interface ExportStep {
    /** [donePages] of the [pageCount] pages are drawn. */
    data class Drawing(val donePages: Int, val pageCount: Int) : ExportStep

    /** Every page is drawn: the file is being written. */
    data object Writing : ExportStep

    /**
     * The file is saved. Other apps can read it at the content URI [uri]. A gray frame is in place
     * of [missingImages] images.
     */
    data class Done(val uri: String, val missingImages: Int = 0) : ExportStep
}

/** An export that was refused. */
class ExportException(
    val reason: Reason,
    /** The page at fault, from 1, or null if there is none. */
    val pageNumber: Int? = null,
) : IOException("Export refused: $reason, page $pageNumber") {
    enum class Reason {
        /** The notebook or the page does not exist or is deleted, or there is no page. */
        MISSING,
        /** The page cannot be read completely: the file would miss some of its ink. */
        PAGE_READ_ONLY,
    }
}
