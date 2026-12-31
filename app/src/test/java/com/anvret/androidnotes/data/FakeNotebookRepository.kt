package com.anvret.androidnotes.data

import com.anvret.androidnotes.data.PageActionException.Reason
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/** Keeps everything in memory, for the ViewModel tests. */
class FakeNotebookRepository : NotebookRepository {
    /** While set, every write and every new read fails with it. */
    var failure: IOException? = null

    /** The notebooks, those in the trash included. */
    val allNotebooks = MutableStateFlow(emptyList<Notebook>())
    val allPages = MutableStateFlow(emptyList<Page>())

    /** The IDs of the pages that have received ink. Add to it to simulate drawing. */
    val inkedPages = mutableSetOf<UUID>()

    private val deviceId = UUID.randomUUID()
    private var clock = 0L

    override val notebooks: Flow<List<Notebook>> =
        combine(allNotebooks, allPages) { notebooks, pages ->
                notebooks
                    .filter { it.deletedAt == null }
                    .sortedByDescending { notebook ->
                        pages
                            .filter { it.notebookId == notebook.id }
                            .maxOfOrNull { it.updatedAt }
                            .let { maxOf(notebook.updatedAt, it ?: 0L) }
                    }
            }
            .onStart { failIfAsked() }

    override val trashedNotebooks: Flow<List<Notebook>> =
        allNotebooks
            .map { all ->
                all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
            }
            .onStart { failIfAsked() }

    override fun pages(notebookId: UUID): Flow<List<Page>> =
        allPages
            .map { all ->
                all.filter { it.notebookId == notebookId && it.deletedAt == null }
                    .sortedBy { it.orderKey }
            }
            .onStart { failIfAsked() }

    override suspend fun createNotebook(
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
    ): Notebook {
        failIfAsked()
        val now = ++clock
        val notebook =
            Notebook(
                id = UUID.randomUUID(),
                title = title,
                defaultFormat = defaultFormat,
                defaultOrientation = defaultOrientation,
                defaultBackground = defaultBackground,
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
                deviceId = deviceId,
            )
        val firstPage = newPage(notebook, FractionalIndex.between(null, null), now)
        allPages.update { it + firstPage }
        allNotebooks.update { it + notebook }
        return notebook
    }

    override suspend fun renameNotebook(id: UUID, title: String) =
        change(id) { if (it.deletedAt == null) it.copy(title = title) else it }

    override suspend fun deleteNotebook(id: UUID) =
        change(id) { if (it.deletedAt == null) it.copy(deletedAt = clock) else it }

    override suspend fun restoreNotebook(id: UUID) = change(id) { it.copy(deletedAt = null) }

    override suspend fun appendPage(notebookId: UUID): PageEdit {
        failIfAsked()
        val notebook = liveNotebook(notebookId)
        return insert(newPage(notebook, orderKeys(notebookId).keyBefore(null), ++clock))
    }

    override suspend fun insertPageBefore(pageId: UUID): PageEdit {
        val page = livePage(pageId)
        val orderKey = orderKeys(page.notebookId).keyBefore(page.orderKey)
        return insert(newPage(liveNotebook(page.notebookId), orderKey, ++clock))
    }

    override suspend fun insertPageAfter(pageId: UUID): PageEdit {
        val page = livePage(pageId)
        val orderKey = orderKeys(page.notebookId).keyAfter(page.orderKey)
        return insert(newPage(liveNotebook(page.notebookId), orderKey, ++clock))
    }

    /** Copies the ink mark, not the strokes: this fake has none. */
    override suspend fun duplicatePage(pageId: UUID): PageEdit {
        val page = livePage(pageId)
        val now = ++clock
        val copy =
            page.copy(
                id = UUID.randomUUID(),
                orderKey = orderKeys(page.notebookId).keyAfter(page.orderKey),
                createdAt = now,
                updatedAt = now,
            )
        if (pageId in inkedPages) inkedPages += copy.id
        return insert(copy)
    }

    override suspend fun deletePage(pageId: UUID): PageEdit {
        val page = livePage(pageId)
        return update(page, page.copy(deletedAt = clock + 1))
    }

    override suspend fun deleteEmptyLastPages(notebookId: UUID): List<PageEdit> {
        failIfAsked()
        liveNotebook(notebookId)
        return livePages(notebookId)
            .drop(1)
            .asReversed()
            .takeWhile { it.id !in inkedPages && it.source == null }
            .map { update(it, it.copy(deletedAt = clock + 1)) }
    }

    override suspend fun movePage(pageId: UUID, afterPageId: UUID?): PageEdit? {
        val page = livePage(pageId)
        val pages = livePages(page.notebookId)
        val previous = pages.getOrNull(pages.indexOfFirst { it.id == pageId } - 1)
        if (afterPageId == pageId || afterPageId == previous?.id) return null
        val target = afterPageId?.let { id ->
            pages.find { it.id == id } ?: throw PageActionException(Reason.PAGE_MISSING)
        }
        val orderKey = orderKeys(page.notebookId).keyAfter(target?.orderKey)
        return update(page, page.copy(orderKey = orderKey))
    }

    override suspend fun setPageBackground(pageId: UUID, background: PageBackground): PageEdit? {
        val page = notImported(livePage(pageId))
        if (page.background == background) return null
        return update(page, page.copy(background = background))
    }

    override suspend fun setPageFormat(
        pageId: UUID,
        format: PageFormat,
        orientation: PageOrientation,
    ): PageEdit? {
        val page = notImported(livePage(pageId))
        val changed = page.withFormat(format, orientation)
        if (changed == page) return null
        if (pageId in inkedPages) throw PageActionException(Reason.PAGE_HAS_INK)
        return update(page, changed)
    }

    override suspend fun applyPageEdit(edit: PageEdit): Page {
        failIfAsked()
        val page =
            allPages.value.find { it.id == edit.pageId }
                ?: throw PageActionException(Reason.PAGE_MISSING)
        liveNotebook(page.notebookId)
        var changed = edit.applyTo(page, clock + 1)
        if (changed.orderKey != page.orderKey) {
            val orderKey = orderKeys(page.notebookId).freeKeyFrom(changed.orderKey)
            changed = changed.copy(orderKey = orderKey)
        }
        return if (changed == page) page else update(page, changed).after
    }

    private fun liveNotebook(id: UUID): Notebook =
        allNotebooks.value.find { it.id == id && it.deletedAt == null }
            ?: throw PageActionException(Reason.NOTEBOOK_MISSING)

    private fun livePage(id: UUID): Page {
        failIfAsked()
        val page =
            allPages.value.find { it.id == id && it.deletedAt == null }
                ?: throw PageActionException(Reason.PAGE_MISSING)
        liveNotebook(page.notebookId)
        return page
    }

    private fun notImported(page: Page): Page =
        if (page.source == null) page else throw PageActionException(Reason.PAGE_IMPORTED)

    private fun livePages(notebookId: UUID): List<Page> =
        allPages.value
            .filter { it.notebookId == notebookId && it.deletedAt == null }
            .sortedBy { it.orderKey }

    private fun orderKeys(notebookId: UUID): List<FractionalIndex> =
        allPages.value.filter { it.notebookId == notebookId }.map { it.orderKey }

    private fun newPage(notebook: Notebook, orderKey: FractionalIndex, now: Long) =
        Page(
            id = UUID.randomUUID(),
            notebookId = notebook.id,
            orderKey = orderKey,
            format = notebook.defaultFormat,
            orientation = notebook.defaultOrientation,
            background = notebook.defaultBackground,
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
            deviceId = deviceId,
        )

    private fun insert(page: Page): PageEdit {
        allPages.update { it + page }
        return PageEdit(before = page.copy(deletedAt = page.createdAt), after = page)
    }

    private fun update(page: Page, changed: Page): PageEdit {
        val after = changed.copy(updatedAt = ++clock)
        allPages.update { all -> all.map { if (it.id == page.id) after else it } }
        return PageEdit(before = page, after = after)
    }

    private fun change(id: UUID, transform: (Notebook) -> Notebook) {
        failIfAsked()
        val now = ++clock
        allNotebooks.update { all ->
            all.map { old ->
                val new = if (old.id == id) transform(old) else old
                if (new == old) old else new.copy(updatedAt = now)
            }
        }
    }

    private fun failIfAsked() {
        failure?.let { throw it }
    }
}
