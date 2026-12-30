package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import java.io.IOException
import java.util.UUID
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

    override val unsavedPages = MutableStateFlow(emptySet<UUID>())

    override suspend fun hasInk(page: Page): Boolean {
        failure?.let { throw it }
        return page.id in inkedPages
    }

    override suspend fun load(page: Page): PageStrokes {
        failure?.let { throw it }
        return PageStrokes(strokes[page.id].orEmpty())
    }

    override fun save(page: Page, edit: StrokeEdit) {
        val changes = edit.deletionChanges.associateBy { it.strokeId }
        val changed =
            strokes[page.id].orEmpty().map { stroke ->
                val change = changes[stroke.id] ?: return@map stroke
                stroke.copy(deletedAt = change.deletedAt, updatedAt = change.updatedAt)
            }
        strokes[page.id] = changed + edit.added
    }

    override fun compact(page: Page): Unit = notFaked()

    override suspend fun saveNewPage(page: Page, strokes: List<Stroke>): Unit = notFaked()

    override fun inkVersions(page: Page): Flow<String> = notFaked()

    override suspend fun deleteNotebook(notebookId: UUID): Unit = notFaked()

    private fun notFaked(): Nothing = error("Not faked yet")
}
