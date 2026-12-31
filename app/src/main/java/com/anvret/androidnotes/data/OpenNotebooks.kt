package com.anvret.androidnotes.data

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Knows which notebooks are on screen, and removes the empty pages at the end of those that are
 * left. The work runs in [scope], which must outlive the screens. Main thread only.
 */
class OpenNotebooks(
    private val repository: NotebookRepository,
    private val scope: CoroutineScope,
) {
    /** A notebook left and opened again is there twice until its first screen is gone. */
    private val openCounts = HashMap<UUID, Int>()
    private val cleanups = HashMap<UUID, Job>()

    fun open(notebookId: UUID) {
        openCounts[notebookId] = (openCounts[notebookId] ?: 0) + 1
    }

    /** Waits until the pages of a notebook that was just left are cleaned up. */
    suspend fun awaitCleanup(notebookId: UUID) {
        cleanups[notebookId]?.join()
    }

    /**
     * To call once for each [open], when the user can no longer draw in the notebook.
     *
     * @param saveLastStrokes runs first: a page that receives ink there is not empty
     */
    fun close(notebookId: UUID, saveLastStrokes: suspend () -> Unit = {}) {
        val left = (openCounts[notebookId] ?: 1) - 1
        if (left > 0) {
            openCounts[notebookId] = left
            scope.launch { saveLastStrokes() }
            return
        }
        openCounts.remove(notebookId)
        cleanups[notebookId] = scope.launch {
            saveLastStrokes()
            try {
                repository.deleteEmptyLastPages(notebookId)
            } catch (_: IOException) {
                // The pages left stay until the notebook is left again.
            }
        }
    }
}
