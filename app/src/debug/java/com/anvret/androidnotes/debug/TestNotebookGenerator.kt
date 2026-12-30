package com.anvret.androidnotes.debug

import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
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
     * trash. A cancellation waits for the end of the current page.
     *
     * @param onPageDone receives the number of pages done, on another thread
     * @throws java.io.IOException for example when the disk is full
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
            var isComplete = false
            try {
                repeat(pageCount) { index ->
                    caller.ensureActive()
                    val page =
                        if (index == 0) notebooks.pages(notebook.id).first().first()
                        else notebooks.appendPage(notebook.id).after
                    fill(page, index)
                    onPageDone(index + 1)
                }
                caller.ensureActive()
                notebooks.renameNotebook(notebook.id, title)
                isComplete = true
            } finally {
                if (!isComplete) notebooks.deleteNotebook(notebook.id)
            }
        }
    }

    /** The strokes are written all at once: only those of one page are in memory. */
    private suspend fun fill(page: Page, index: Int) {
        val dense = DensePage(index)
        // Before the ink: the format can no longer change after it.
        val sized = notebooks.setPageFormat(page.id, dense.format, dense.orientation)?.after ?: page
        val ready = notebooks.setPageBackground(page.id, dense.background)?.after ?: sized
        strokes.saveNewPage(ready, denseStrokes(ready, index, dense.strokeCount))
    }
}
