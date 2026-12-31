package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.HiddenInk
import com.anvret.androidnotes.data.NotebookCopy
import com.anvret.androidnotes.data.NotebookDao
import com.anvret.androidnotes.data.NotebookMergeResult
import com.anvret.androidnotes.data.NotebookMerger
import com.anvret.androidnotes.data.NotebookOutcome
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.PageCopy
import com.anvret.androidnotes.data.PageOutcome
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.TrashPurge
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.toEntity
import com.anvret.androidnotes.data.toModel
import com.anvret.androidnotes.data.withIOExceptions
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The `deletedAt` of a notebook whose purge has started, see `TrashDao`. */
private const val PURGE_STARTED = 0L

/**
 * Applies the [rules][mergePages] to the files and to the rows, one page at a time. What is already
 * done stays done if the app is killed or the disk is full, and a second merge ends in the same
 * state as if the first one had gone to its end. The order of the writes matters:
 * 1. The row of a new notebook, before its folder: the purge of the assets counts on it.
 * 2. For each page, its ink then its row, when the page is new (without its row it does not show)
 *    or ends up deleted. Its row then its ink, when it ends up visible: between both the page would
 *    otherwise be a deleted one with ink, and [mergePages] would believe in its deletion. The paper
 *    always goes first.
 * 3. The row of the notebook, once the dates of all its ink are known.
 *
 * There must be one instance for the whole app, so that two merges never overlap.
 *
 * @param main the thread of [openNotebooks]
 * @param dispatcher where the pages are compared
 */
class RoomNotebookMerger(
    private val dao: NotebookDao,
    private val repository: RoomNotebookRepository,
    private val strokeRepository: StrokeRepository,
    private val assets: AssetRepository,
    private val trashPurge: TrashPurge,
    private val openNotebooks: OpenNotebooks,
    private val main: CoroutineDispatcher = Dispatchers.Main,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : NotebookMerger {
    private val merging = Mutex()

    override suspend fun merge(copy: NotebookCopy): NotebookMergeResult =
        withContext(dispatcher) {
            merging.withLock {
                if (copy.isPurged) NotebookMergeResult(purge(copy.notebook.id))
                else withIOExceptions { mergeNotebook(copy) }
            }
        }

    override suspend fun applyPurgeMark(notebookId: UUID): NotebookOutcome =
        withContext(dispatcher) { merging.withLock { purge(notebookId) } }

    private suspend fun purge(id: UUID): NotebookOutcome {
        if (withIOExceptions { dao.notebook(id) } == null) return NotebookOutcome.PURGED
        return withContext(main) {
            openNotebooks.awaitCleanup(id)
            // What is written on screen would be dropped without a word.
            openNotebooks.runIfClosed(id, openNotebooks.visits(id)) {
                trashPurge.purgeNotebook(id)
                NotebookOutcome.PURGED
            } ?: NotebookOutcome.WAITS_FOR_CLOSE
        }
    }

    private suspend fun mergeNotebook(copy: NotebookCopy): NotebookMergeResult {
        val id = copy.notebook.id
        val row = dao.notebook(id)
        if (copy.notebook.deletedAt == PURGE_STARTED || row?.deletedAt == PURGE_STARTED) {
            return NotebookMergeResult(NotebookOutcome.BEING_PURGED)
        }
        if (row == null) {
            // It may have been purged since the app started. Its row went last, so that is over.
            strokeRepository.allowNotebook(id)
            dao.insertNotebook(copy.notebook.toEntity())
        }
        val pages = LinkedHashMap<UUID, PageOutcome>()
        val missingAssets = LinkedHashSet<AssetHash>()
        val hiddenInk = LinkedHashMap<UUID, Set<HiddenInk>>()
        for (page in copy.pages) {
            pages[page.page.id] =
                try {
                    val saved = mergePage(id, page)
                    missingAssets += saved.missingAssets
                    if (saved.hiddenInk.isNotEmpty()) hiddenInk[page.page.id] = saved.hiddenInk
                    saved.outcome
                } catch (_: PurgeStartedException) {
                    return NotebookMergeResult(NotebookOutcome.BEING_PURGED)
                } catch (e: IOException) {
                    PageOutcome.Failed(e)
                }
        }
        val isAllRead =
            pages.values.all {
                it == PageOutcome.Merged || it == PageOutcome.WaitsForClose
            }
        val outcome = mergeRow(copy.notebook, isAllRead)
        return NotebookMergeResult(outcome, pages, missingAssets, hiddenInk)
    }

    private suspend fun mergePage(notebookId: UUID, copy: PageCopy): SavedPage {
        val pageId = copy.page.id
        if (copy.page.notebookId != notebookId) return SavedPage(PageOutcome.InAnotherNotebook)
        val content = copy.read()
        content.readOnly?.let {
            return SavedPage(PageOutcome.NotReadable(it, isHere = false))
        }
        val visits =
            withContext(main) {
                openNotebooks.inks(notebookId).forEach { it.awaitSettled(pageId) }
                // If it was closed meanwhile, or just before.
                openNotebooks.awaitCleanup(notebookId)
                openNotebooks.visits(notebookId)
            }
        // Not cancelled between both: the screen would not have what the files have.
        return withContext(NonCancellable) {
            var merged: PageStrokes? = null
            try {
                repository.pageAction {
                    savePage(copy.page, content, visits, onInkSaved = { merged = it })
                }
            } finally {
                // Even if the row could not be written after the ink.
                merged?.let { showMerged(notebookId, pageId, it) }
            }
        }
    }

    /** On the screens of now: the notebook may have been opened or closed since the start. */
    private suspend fun showMerged(notebookId: UUID, pageId: UUID, content: PageStrokes) =
        withContext(main) {
            openNotebooks.inks(notebookId).forEach { it.showMerged(pageId, content) }
        }

    private class SavedPage(
        val outcome: PageOutcome,
        val missingAssets: Set<AssetHash> = emptySet(),
        val hiddenInk: Set<HiddenInk> = emptySet(),
    )

    /** No page action runs meanwhile, so the row does not change between its read and its write. */
    private suspend fun savePage(
        copy: Page,
        copyContent: PageStrokes,
        visits: Int,
        onInkSaved: (PageStrokes) -> Unit,
    ): SavedPage {
        val notebook = dao.notebook(copy.notebookId)
        if (notebook == null || notebook.deletedAt == PURGE_STARTED) throw PurgeStartedException()
        val row = dao.page(copy.id)?.toModel()
        if (row != null && row.notebookId != copy.notebookId) {
            return SavedPage(PageOutcome.InAnotherNotebook)
        }
        // Even without a row: an interrupted merge may have left the ink.
        val content = strokeRepository.load(row ?: copy)
        content.readOnly?.let {
            return SavedPage(PageOutcome.NotReadable(it, isHere = true))
        }
        val other = PageState(copy, copyContent.toPageContent())
        val ink = content.toPageContent()
        // A page that this device never had says nothing: neither that it was empty here.
        val local = if (row == null && ink.isEmpty) other else PageState(row ?: copy, ink)
        val merged = mergePages(local, other)
        val page = merged.page
        val hashes = merged.content.images.mapTo(LinkedHashSet()) { it.assetHash }
        page.source?.let { hashes += it.hash }
        val papers = listOfNotNull(row?.size, copy.size)

        if (row == null) {
            onInkSaved(strokeRepository.merge(page, copyContent))
            expectOnScreen(page)
            dao.insertPage(page.toEntity(), hashes.map { PageAssetEntity(page.id, it.value) })
            return SavedPage(
                PageOutcome.Merged,
                assets.addAllToPage(page.id, hashes),
                merged.hiddenInk(papers),
            )
        }
        // The paper always comes before the ink, which decides who can change it.
        val paperOnly =
            row.copy(format = page.format, orientation = page.orientation, size = page.size)
        val first = if (page.deletedAt == null) page else paperOnly
        replacePage(row, first)
        val missing = assets.addAllToPage(page.id, hashes)
        onInkSaved(strokeRepository.merge(first, copyContent))
        if (row.deletedAt != null || page.deletedAt == null) {
            replacePage(first, page)
            return SavedPage(PageOutcome.Merged, missing, merged.hiddenInk(papers))
        }
        // On screen the user could be about to write on it: a new stroke would go away with it.
        val isDeleted =
            withContext(main) {
                openNotebooks.runIfClosed(page.notebookId, visits) { replacePage(first, page) }
            }
        if (isDeleted != null) {
            return SavedPage(PageOutcome.Merged, missing, merged.hiddenInk(papers))
        }
        // The page still shows for now.
        val shown = merged.copy(page = page.copy(deletedAt = null))
        return SavedPage(PageOutcome.WaitsForClose, missing, shown.hiddenInk(papers))
    }

    private suspend fun replacePage(row: Page, new: Page) {
        if (new == row) return
        expectOnScreen(new)
        if (dao.updatePage(new.toEntity()) == 0) throw IOException("Page ${row.id} is gone")
    }

    /** The screens must know it before the list of the pages changes. */
    private suspend fun expectOnScreen(page: Page) =
        withContext(main) {
            openNotebooks.inks(page.notebookId).forEach { it.expectPage(page) }
        }

    /**
     * @param isAllRead whether all the ink of the copy is now on this device: ink that could not be
     *   read may be newer than the deletion of the notebook
     */
    private suspend fun mergeRow(copy: Notebook, isAllRead: Boolean): NotebookOutcome {
        while (true) {
            val visits =
                withContext(main) {
                    openNotebooks.awaitCleanup(copy.id)
                    openNotebooks.visits(copy.id)
                }
            val row = dao.notebook(copy.id)?.toModel()
            if (row == null || row.deletedAt == PURGE_STARTED) return NotebookOutcome.BEING_PURGED
            var merged = mergeNotebooks(row, copy, lastInkAt = null)
            if (merged.deletedAt != null) {
                val ink = lastInkOf(row.id)
                merged = mergeNotebooks(row, copy, ink.lastChangeAt)
                if (merged.deletedAt != null && row.deletedAt == null) {
                    if (!isAllRead || !ink.isComplete) return NotebookOutcome.DELETION_REFUSED
                    // Reading all the ink takes time: some may have been written since.
                    val isDeleted =
                        withContext(main) {
                            openNotebooks.runIfClosed(row.id, visits) {
                                replaceNotebook(row, merged)
                            }
                        }
                    if (isDeleted == true) return NotebookOutcome.MERGED
                    if (isDeleted == null && isOpen(row.id)) return NotebookOutcome.WAITS_FOR_CLOSE
                    // Opened and closed, or renamed meanwhile.
                    continue
                }
            }
            if (merged == row || replaceNotebook(row, merged)) return NotebookOutcome.MERGED
            // Renamed, deleted or restored meanwhile: again from what it is now.
        }
    }

    private class LastInk(val lastChangeAt: Long?, val isComplete: Boolean)

    /** All the pages count, those that the copy does not have included. */
    private suspend fun lastInkOf(notebookId: UUID): LastInk {
        var last: Long? = null
        var isComplete = true
        for (page in dao.allPages(notebookId)) {
            val content = strokeRepository.load(page.toModel())
            // What could be read of a damaged page counts all the same.
            if (content.readOnly != null) isComplete = false
            last = listOfNotNull(last, content.toPageContent().lastChangeAt).maxOrNull()
        }
        return LastInk(last, isComplete)
    }

    private suspend fun replaceNotebook(row: Notebook, merged: Notebook): Boolean =
        dao.replaceNotebook(
            id = row.id,
            seenUpdatedAt = row.updatedAt,
            title = merged.title,
            defaultFormat = merged.defaultFormat,
            defaultOrientation = merged.defaultOrientation,
            defaultBackground = merged.defaultBackground,
            createdAt = merged.createdAt,
            updatedAt = merged.updatedAt,
            deletedAt = merged.deletedAt,
            deviceId = merged.deviceId,
        ) > 0

    private suspend fun isOpen(notebookId: UUID): Boolean =
        withContext(main) { openNotebooks.isOpen(notebookId) }

    private class PurgeStartedException : IOException("The purge of the notebook has started")
}

private fun PageStrokes.toPageContent() = PageContent(strokes, images)
