package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Keeps the strokes in memory. The pages with ink are apart: give it
 * [FakeNotebookRepository.inkedPages].
 */
class FakeStrokeRepository(private val inkedPages: Set<UUID>) : StrokeRepository {
    /** While set, every read fails with it. */
    var failure: IOException? = null

    /** By page ID, in the order they were saved. */
    val strokes = mutableMapOf<UUID, List<Stroke>>()

    /** By page ID, in drawing order, like the files. */
    val images = mutableMapOf<UUID, List<PageImage>>()

    /** How many times [save] was called: one journal record each. */
    var savedEdits = 0
        private set

    /** The pages that open read-only. */
    val readOnlyPages = mutableMapOf<UUID, ReadOnlyReason>()

    /** While set, a read takes the strokes, then waits for it. */
    var loadGate: CompletableDeferred<Unit>? = null

    /** In the order of the calls. */
    val loadedPages = mutableListOf<UUID>()
    val compactedPages = mutableListOf<UUID>()

    /** Called by each compaction. */
    var onCompact: () -> Unit = {}

    override val unsavedPages = MutableStateFlow(emptySet<UUID>())

    override suspend fun hasInk(page: Page): Boolean {
        failure?.let { throw it }
        return page.id in inkedPages || page.id in strokes || page.id in images
    }

    override suspend fun load(page: Page): PageStrokes {
        failure?.let { throw it }
        loadedPages += page.id
        val content =
            PageStrokes(
                strokes[page.id].orEmpty(),
                readOnlyPages[page.id],
                images[page.id].orEmpty(),
            )
        loadGate?.await()
        return content
    }

    override fun save(page: Page, edit: StrokeEdit) {
        check(page.id !in readOnlyPages) { "Would be tried again for ever" }
        savedEdits++
        val changes = edit.deletionChanges.associateBy { it.strokeId }
        val changed =
            strokes[page.id].orEmpty().map { stroke ->
                val change = changes[stroke.id] ?: return@map stroke
                stroke.copy(deletedAt = change.deletedAt, updatedAt = change.updatedAt)
            }
        strokes[page.id] = changed + edit.added
        if (edit.images.isNotEmpty()) {
            val states = (images[page.id].orEmpty() + edit.images).associateBy { it.id }
            images[page.id] = states.values.sortedWith(PageImage.DRAWING_ORDER)
        }
    }

    override fun compact(page: Page) {
        compactedPages += page.id
        onCompact()
    }

    override suspend fun saveNewPage(
        page: Page,
        strokes: List<Stroke>,
        images: List<PageImage>,
    ): Unit = notFaked()

    override suspend fun merge(page: Page, copy: PageStrokes): PageStrokes = notFaked()

    override suspend fun loadForBackup(page: Page): StoredPage = notFaked()

    override suspend fun replaceDamaged(page: Page, copy: PageStrokes): PageStrokes = notFaked()

    override suspend fun saveDamagedPage(page: Page, files: List<DamagedFile>): Unit = notFaked()

    override fun inkVersions(page: Page): Flow<String> = notFaked()

    override suspend fun deleteNotebook(notebookId: UUID): Unit = notFaked()

    override fun allowNotebook(notebookId: UUID): Unit = notFaked()

    private fun notFaked(): Nothing = error("Not faked yet")
}
