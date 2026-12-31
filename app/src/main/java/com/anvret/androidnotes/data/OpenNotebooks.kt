package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Longer than the animation from a notebook to the library. */
private val CLOSE_TIMEOUT = 2.seconds

/** The ink of a notebook on screen, for a merge. Main thread only. */
interface OpenInk {
    /**
     * Waits until all that was written on a page is given to [StrokeRepository.save], and nothing
     * touches the screen.
     */
    suspend fun awaitSettled(pageId: UUID)

    /**
     * To call just before a merge writes the row of a page: the list of the pages then changes only
     * once nothing touches the screen.
     */
    fun expectPage(page: Page)

    /**
     * Shows what a merge changed on a page, as soon as nothing touches the screen. It cannot be
     * undone. Does nothing if the page is not loaded.
     *
     * @param content what [StrokeRepository.merge] returned. Strokes saved since stay.
     */
    suspend fun showMerged(pageId: UUID, content: PageStrokes)
}

/**
 * Knows which notebooks are on screen, and removes the empty pages at the end of those that are
 * left. The work runs in [scope], which must outlive the screens. Main thread only.
 */
class OpenNotebooks(
    private val repository: NotebookRepository,
    private val scope: CoroutineScope,
) {
    /** A notebook left and opened again is there twice until its first screen is gone. */
    private val openCounts = MutableStateFlow(emptyMap<UUID, Int>())
    private val cleanups = HashMap<UUID, Job>()
    private val inks = HashMap<UUID, List<OpenInk>>()

    /** How many times each notebook was opened or closed. */
    private val visits = HashMap<UUID, Int>()

    /** @param ink what shows the notebook, for the merge */
    fun open(notebookId: UUID, ink: OpenInk? = null) {
        visits.merge(notebookId, 1, Int::plus)
        openCounts.value += notebookId to (openCounts.value[notebookId] ?: 0) + 1
        if (ink != null) inks[notebookId] = inks[notebookId].orEmpty() + ink
    }

    fun isOpen(notebookId: UUID): Boolean = notebookId in openCounts.value

    /** What shows a notebook now. */
    fun inks(notebookId: UUID): List<OpenInk> = inks[notebookId].orEmpty()

    /**
     * Changes when the notebook is opened or closed: if it is the same as before, nobody could
     * write in a notebook that was closed then.
     */
    fun visits(notebookId: UUID): Int = visits[notebookId] ?: 0

    /** Waits until the pages of a notebook that was just left are cleaned up. */
    suspend fun awaitCleanup(notebookId: UUID) {
        while (true) {
            val cleanup = cleanups[notebookId]?.takeIf { it.isActive } ?: return
            cleanup.join()
        }
    }

    /**
     * Runs [action], which deletes something in a notebook, unless it is on screen or was since
     * [seenVisits]. If it is opened meanwhile, its screen waits for the end, as for a cleanup.
     *
     * @param seenVisits the [visits] when the caller looked at the ink
     * @return null if [action] did not run
     */
    suspend fun <T : Any> runIfClosed(
        notebookId: UUID,
        seenVisits: Int,
        action: suspend () -> T,
    ): T? {
        if (isOpen(notebookId) || visits(notebookId) != seenVisits) return null
        val running = Job()
        cleanups[notebookId] = running
        try {
            return action()
        } finally {
            running.complete()
        }
    }

    /**
     * For the screen shown after a notebook, which can be used while the notebook still goes away:
     * waits until it is closed, then as [awaitCleanup]. Gives up waiting for the close after a
     * while, in case the user went back into the notebook.
     */
    suspend fun awaitClosed(notebookId: UUID) {
        withTimeoutOrNull(CLOSE_TIMEOUT) { openCounts.first { notebookId !in it } }
        awaitCleanup(notebookId)
    }

    /**
     * To call once for each [open], when the user can no longer draw in the notebook.
     *
     * @param ink the one given to [open]
     * @param saveLastStrokes runs first: a page that receives ink there is not empty
     */
    fun close(
        notebookId: UUID,
        ink: OpenInk? = null,
        saveLastStrokes: suspend () -> Unit = {},
    ) {
        if (ink != null) {
            val others = inks[notebookId].orEmpty() - ink
            if (others.isEmpty()) inks -= notebookId else inks[notebookId] = others
        }
        val left = (openCounts.value[notebookId] ?: 1) - 1
        if (left > 0) {
            openCounts.value += notebookId to left
            scope.launch { saveLastStrokes() }
            return
        }
        visits.merge(notebookId, 1, Int::plus)
        val previous = cleanups[notebookId]
        cleanups[notebookId] = scope.launch {
            saveLastStrokes()
            // Who waits for this one waits for [runIfClosed] too.
            previous?.join()
            try {
                repository.deleteEmptyLastPages(notebookId)
            } catch (_: IOException) {
                // The pages left stay until the notebook is left again.
            }
        }
        // Last: those who wait for it then look for the cleanup.
        openCounts.value -= notebookId
    }
}
