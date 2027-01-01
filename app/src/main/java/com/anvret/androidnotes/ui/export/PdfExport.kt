package com.anvret.androidnotes.ui.export

import com.anvret.androidnotes.export.ExportException
import com.anvret.androidnotes.export.ExportStep
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What the screen shows of an export. Null when there is none. */
sealed interface PdfExportUiState {
    data class Running(
        val donePages: Int = 0,
        /** 0 until it is known. */
        val pageCount: Int = 0,
        /** The pages are drawn, the file is being written. */
        val isWriting: Boolean = false,
    ) : PdfExportUiState

    /**
     * The file is in the Downloads folder, at the content URI [uri]. Some images may be missing in
     * it.
     */
    data class Saved(val uri: String, val missingImages: Int = 0) : PdfExportUiState

    data class Failed(
        val error: PdfExportError,
        /** The page at fault, from 1, if there is one. */
        val pageNumber: Int? = null,
    ) : PdfExportUiState
}

enum class PdfExportError {
    MISSING,
    PAGE_READ_ONLY,
    STORAGE,
}

/** Runs the exports of a ViewModel, one at a time, and tells it what to [show]. */
class PdfExport(
    private val scope: CoroutineScope,
    private val show: (PdfExportUiState?) -> Unit,
) {
    private var job: Job? = null

    /** Does nothing while another export is running. */
    fun start(steps: Flow<ExportStep>) {
        if (job?.isActive == true) return
        show(PdfExportUiState.Running())
        job = scope.launch {
            try {
                steps.collect { show(it.toUiState()) }
            } catch (e: IOException) {
                // A write that fails after a cancel: nobody waits for it any more.
                ensureActive()
                show(e.toUiState())
            }
        }
    }

    /** Cancels the export, or ends it once its result is read. */
    fun close() {
        job?.cancel()
        show(null)
    }
}

private fun ExportStep.toUiState(): PdfExportUiState =
    when (this) {
        is ExportStep.Drawing -> PdfExportUiState.Running(donePages, pageCount)
        ExportStep.Writing -> PdfExportUiState.Running(isWriting = true)
        is ExportStep.Done -> PdfExportUiState.Saved(uri, missingImages)
    }

private fun IOException.toUiState(): PdfExportUiState {
    val refusal = this as? ExportException
    val error =
        when (refusal?.reason) {
            ExportException.Reason.MISSING -> PdfExportError.MISSING
            ExportException.Reason.PAGE_READ_ONLY -> PdfExportError.PAGE_READ_ONLY
            null -> PdfExportError.STORAGE
        }
    return PdfExportUiState.Failed(error, refusal?.pageNumber)
}
