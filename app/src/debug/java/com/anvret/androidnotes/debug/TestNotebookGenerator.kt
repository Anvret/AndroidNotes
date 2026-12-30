package com.anvret.androidnotes.debug

import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Makes a notebook full of ink, to measure the app with (issue #28). It goes through the
 * repositories, so its files are those of a real notebook.
 *
 * @param incompleteTitle the title until the last page is there. If the app is killed, it stays:
 *   the notebook is then a valid one, with fewer pages.
 */
internal class TestNotebookGenerator(
    private val notebooks: NotebookRepository,
    private val strokes: StrokeRepository,
    private val title: String,
    private val incompleteTitle: String,
    val pageCount: Int = 100,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    /**
     * Adds a new notebook at each call. If it fails or is cancelled, what was made goes to the
     * trash, if the disk still allows it. A cancellation waits for the end of the current page.
     *
     * @param onPageDone receives the number of pages done, on another thread
     * @throws IOException for example when the disk is full, or when the user changed the notebook
     *   meanwhile
     */
    suspend fun generate(onPageDone: (Int) -> Unit = {}) {
        val caller = currentCoroutineContext()
        // Otherwise a cancellation could hide the ID of a notebook that was just created.
        withContext(NonCancellable + dispatcher) {
            val first = DensePage(0)
            val notebook =
                notebooks.createNotebook(
                    incompleteTitle,
                    first.format,
                    first.orientation,
                    first.background,
                )
            try {
                val pageIds = HashSet<UUID>()
                repeat(pageCount) { index ->
                    caller.ensureActive()
                    val page =
                        if (index == 0) notebooks.pages(notebook.id).first().first()
                        else notebooks.appendPage(notebook.id).after
                    fill(page, index)
                    pageIds += page.id
                    onPageDone(index + 1)
                }
                caller.ensureActive()
                // Leaving the notebook deletes its last page if it has no ink yet.
                val livePages = notebooks.pages(notebook.id).first().map { it.id }
                if (!livePages.containsAll(pageIds)) throw IOException("A page was deleted")
                notebooks.renameNotebook(notebook.id, title)
            } catch (e: Throwable) {
                try {
                    notebooks.deleteNotebook(notebook.id)
                } catch (deleteError: IOException) {
                    e.addSuppressed(deleteError)
                }
                throw e
            }
        }
    }

    /** The strokes are written all at once: only those of one page are in memory. */
    private suspend fun fill(page: Page, index: Int) {
        val dense = DensePage(index)
        // Before the ink: the format can no longer change after it.
        val sized = notebooks.setPageFormat(page.id, dense.format, dense.orientation)?.after ?: page
        val ready = notebooks.setPageBackground(page.id, dense.background)?.after ?: sized
        val ink = denseStrokes(ready, index, dense.strokeCount)
        try {
            strokes.saveNewPage(ready, ink)
        } catch (e: CancellationException) {
            // It is an IllegalStateException too.
            throw e
        } catch (e: IllegalStateException) {
            throw IOException("The user wrote on the page before its ink", e)
        }
    }
}
