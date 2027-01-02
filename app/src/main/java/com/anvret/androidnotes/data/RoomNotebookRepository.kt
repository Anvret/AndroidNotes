package com.anvret.androidnotes.data

import android.database.SQLException
import com.anvret.androidnotes.data.PageActionException.Reason
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** There must be one instance per database: [pageActions] protects the pages of only this one. */
class RoomNotebookRepository(
    private val dao: NotebookDao,
    private val deviceIdStore: DeviceIdStore,
    private val strokeRepository: StrokeRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : NotebookRepository {
    override val notebooks: Flow<List<Notebook>> =
        dao.notebooks().map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override val trashedNotebooks: Flow<List<Notebook>> =
        dao.trashedNotebooks().map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override fun pages(notebookId: UUID): Flow<List<Page>> =
        dao.pages(notebookId).map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override suspend fun createNotebook(
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
    ): Notebook {
        val createdAt = now()
        val deviceId = deviceIdStore.get()
        val notebook =
            Notebook(
                id = UUID.randomUUID(),
                title = title,
                defaultFormat = defaultFormat,
                defaultOrientation = defaultOrientation,
                defaultBackground = defaultBackground,
                createdAt = createdAt,
                updatedAt = createdAt,
                deletedAt = null,
                deviceId = deviceId,
            )
        val firstPage = newPage(notebook, FractionalIndex.between(null, null), createdAt, deviceId)
        withIOExceptions { dao.insert(notebook.toEntity(), firstPage.toEntity()) }
        return notebook
    }

    override suspend fun renameNotebook(id: UUID, title: String) = withIOExceptions {
        dao.rename(id, title, now())
    }

    override suspend fun deleteNotebook(id: UUID) = withIOExceptions { dao.delete(id, now()) }

    override suspend fun restoreNotebook(id: UUID) = withIOExceptions { dao.restore(id, now()) }

    /** Held from the first read of a page action to its last write. */
    private val pageActions = Mutex()

    override suspend fun appendPage(notebookId: UUID): PageEdit = pageAction {
        val notebook = liveNotebook(notebookId)
        insertNewPage(notebook, orderKeys(notebookId).keyBefore(null))
    }

    override suspend fun insertPageBefore(pageId: UUID): PageEdit = pageAction {
        val page = livePage(pageId)
        val orderKey = orderKeys(page.notebookId).keyBefore(page.orderKey)
        insertNewPage(liveNotebook(page.notebookId), orderKey)
    }

    override suspend fun insertPageAfter(pageId: UUID): PageEdit = pageAction {
        val page = livePage(pageId)
        val orderKey = orderKeys(page.notebookId).keyAfter(page.orderKey)
        insertNewPage(liveNotebook(page.notebookId), orderKey)
    }

    override suspend fun duplicatePage(pageId: UUID): PageEdit = pageAction {
        val page = livePage(pageId)
        val content = strokeRepository.load(page)
        if (content.readOnly != null) throw PageActionException(Reason.PAGE_READ_ONLY)
        val createdAt = now()
        val deviceId = deviceIdStore.get()
        val copy =
            page.copy(
                id = UUID.randomUUID(),
                orderKey = orderKeys(page.notebookId).keyAfter(page.orderKey),
                createdAt = createdAt,
                updatedAt = createdAt,
                deviceId = deviceId,
            )
        val images =
            content.images
                .filter { it.deletedAt == null }
                .map {
                    it.copy(
                        id = UUID.randomUUID(),
                        deviceId = deviceId,
                        createdAt = createdAt,
                        updatedAt = createdAt,
                    )
                }
        val strokes =
            content.strokes
                .filter { it.deletedAt == null }
                .map {
                    it.copy(
                        id = UUID.randomUUID(),
                        deviceId = deviceId,
                        createdAt = createdAt,
                        updatedAt = createdAt,
                    )
                }
        // The row comes last: until then the page does not exist, and a failure or a crash leaves
        // at most a file that nothing points to.
        if (strokes.isNotEmpty() || images.isNotEmpty()) {
            strokeRepository.saveNewPage(copy, strokes, images)
        }
        insert(copy, images.map { it.assetHash })
    }

    override suspend fun deletePage(pageId: UUID): PageEdit = pageAction {
        val page = livePage(pageId)
        update(page, page.copy(deletedAt = now()))
    }

    override suspend fun deleteEmptyLastPages(notebookId: UUID): List<PageEdit> = pageAction {
        liveNotebook(notebookId)
        val pages = dao.allPages(notebookId).filter { it.deletedAt == null }
        val deleted = ArrayList<PageEdit>()
        for (entity in pages.drop(1).asReversed()) {
            val page = entity.toModel()
            if (page.source != null) break
            deleted +=
                updateIfEmpty(page, page.copy(deletedAt = now())) {
                    // The asset of an image is there before the image itself.
                    !strokeRepository.hasInk(page) && !dao.hasAssets(page.id)
                } ?: break
        }
        deleted
    }

    override suspend fun movePage(pageId: UUID, afterPageId: UUID?): PageEdit? = pageAction {
        val page = livePage(pageId)
        val pages = dao.allPages(page.notebookId).map { it.toModel() }
        val livePages = pages.filter { it.deletedAt == null }
        val previous = livePages.getOrNull(livePages.indexOfFirst { it.id == pageId } - 1)
        if (afterPageId == pageId || afterPageId == previous?.id) return@pageAction null
        val target = afterPageId?.let { id ->
            livePages.find { it.id == id } ?: throw PageActionException(Reason.PAGE_MISSING)
        }
        val orderKey = pages.map { it.orderKey }.keyAfter(target?.orderKey)
        update(page, page.copy(orderKey = orderKey))
    }

    override suspend fun setPageBackground(pageId: UUID, background: PageBackground): PageEdit? =
        pageAction {
            val page = notImported(livePage(pageId))
            if (page.background == background) return@pageAction null
            update(page, page.copy(background = background))
        }

    override suspend fun setPageFormat(
        pageId: UUID,
        format: PageFormat,
        orientation: PageOrientation,
    ): PageEdit? = pageAction {
        val page = notImported(livePage(pageId))
        val changed = page.withFormat(format, orientation)
        if (changed == page) return@pageAction null
        updateIfEmpty(page, changed) { !strokeRepository.hasInk(page) }
            ?: throw PageActionException(Reason.PAGE_HAS_INK)
    }

    override suspend fun applyPageEdit(edit: PageEdit): Page = pageAction {
        val page =
            dao.page(edit.pageId)?.toModel() ?: throw PageActionException(Reason.PAGE_MISSING)
        liveNotebook(page.notebookId)
        var changed = edit.applyTo(page, now())
        if (changed.orderKey != page.orderKey) {
            val orderKey = orderKeys(page.notebookId).freeKeyFrom(changed.orderKey)
            changed = changed.copy(orderKey = orderKey)
        }
        // A refusal would block the history: the rest of the edit is done.
        if (!changed.hasSamePaperAs(page) && hasVisibleInk(page)) {
            changed =
                changed.copy(
                    format = page.format,
                    orientation = page.orientation,
                    size = page.size,
                )
        }
        if (changed == page) page else update(page, changed).after
    }

    private fun Page.hasSamePaperAs(other: Page) =
        format == other.format && orientation == other.orientation && size == other.size

    /**
     * Deleted strokes do not count: the history has just undone them. When unsure, there is some.
     */
    private suspend fun hasVisibleInk(page: Page): Boolean {
        val content = strokeRepository.load(page)
        return content.readOnly != null ||
            content.strokes.any { it.deletedAt == null } ||
            content.images.any { it.deletedAt == null }
    }

    /** The merge uses it too: nothing else writes a page row meanwhile. */
    internal suspend fun <T> pageAction(action: suspend () -> T): T =
        withContext(NonCancellable) {
            pageActions.withLock { withIOExceptions { action() } }
        }

    private suspend fun liveNotebook(id: UUID): Notebook =
        dao.notebook(id)?.toModel()?.takeIf { it.deletedAt == null }
            ?: throw PageActionException(Reason.NOTEBOOK_MISSING)

    private suspend fun livePage(id: UUID): Page {
        val page =
            dao.page(id)?.toModel()?.takeIf { it.deletedAt == null }
                ?: throw PageActionException(Reason.PAGE_MISSING)
        liveNotebook(page.notebookId)
        return page
    }

    private fun notImported(page: Page): Page =
        if (page.source == null) page else throw PageActionException(Reason.PAGE_IMPORTED)

    /** Deleted pages count too: undo can bring them back, and two pages must not share a key. */
    private suspend fun orderKeys(notebookId: UUID): List<FractionalIndex> =
        dao.allPages(notebookId).map { FractionalIndex(it.orderKey) }

    private suspend fun insertNewPage(notebook: Notebook, orderKey: FractionalIndex): PageEdit =
        insert(newPage(notebook, orderKey, now(), deviceIdStore.get()))

    /** @param images the assets of the images of the page; that of its source is added here */
    private suspend fun insert(page: Page, images: List<AssetHash> = emptyList()): PageEdit {
        val assets = (images + listOfNotNull(page.source?.hash)).distinct()
        dao.insertPage(page.toEntity(), assets.map { PageAssetEntity(page.id, it.value) })
        return PageEdit(before = page.copy(deletedAt = page.createdAt), after = page)
    }

    /** `updatedAt` increases even if the clock went back: the newest one wins. */
    private suspend fun update(page: Page, changed: Page): PageEdit {
        val after = changed.copy(updatedAt = maxOf(now(), page.updatedAt + 1))
        if (dao.updatePage(after.toEntity()) == 0) {
            throw PageActionException(Reason.PAGE_MISSING)
        }
        return PageEdit(before = page, after = after)
    }

    /**
     * Returns null, with the page as it was, unless [isEmpty]. Saving a stroke never waits, so one
     * can arrive between the check and the update: check again, and take the update back.
     */
    private suspend fun updateIfEmpty(
        page: Page,
        changed: Page,
        isEmpty: suspend () -> Boolean,
    ): PageEdit? {
        if (!isEmpty()) return null
        val edit = update(page, changed)
        var isStillEmpty = false
        try {
            isStillEmpty = isEmpty()
        } finally {
            if (!isStillEmpty) update(edit.after, page)
        }
        return edit.takeIf { isStillEmpty }
    }
}

private fun newPage(
    notebook: Notebook,
    orderKey: FractionalIndex,
    createdAt: Long,
    deviceId: UUID,
) =
    Page(
        id = UUID.randomUUID(),
        notebookId = notebook.id,
        orderKey = orderKey,
        format = notebook.defaultFormat,
        orientation = notebook.defaultOrientation,
        background = notebook.defaultBackground,
        createdAt = createdAt,
        updatedAt = createdAt,
        deletedAt = null,
        deviceId = deviceId,
    )

/** SQLite reports a full or broken disk with its own unchecked exceptions. */
internal inline fun <T> withIOExceptions(block: () -> T): T =
    try {
        block()
    } catch (e: SQLException) {
        throw IOException("Database access failed", e)
    }

private fun <T> Flow<T>.withIOExceptions(): Flow<T> = catch { withIOExceptions { throw it } }
