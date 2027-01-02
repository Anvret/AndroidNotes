package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.AssetImporter
import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupProgress
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.DamagedFile
import com.anvret.androidnotes.data.HiddenInk
import com.anvret.androidnotes.data.NotebookCopy
import com.anvret.androidnotes.data.NotebookDao
import com.anvret.androidnotes.data.NotebookMergeResult
import com.anvret.androidnotes.data.NotebookMerger
import com.anvret.androidnotes.data.NotebookOutcome
import com.anvret.androidnotes.data.PURGE_STARTED
import com.anvret.androidnotes.data.PageCopy
import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.data.PageOutcome
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.RestoreReport
import com.anvret.androidnotes.data.strokes.readPageFile
import com.anvret.androidnotes.data.withIOExceptions
import com.anvret.androidnotes.model.AssetHash
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val PURGED_MEANWHILE = setOf(NotebookOutcome.PURGED, NotebookOutcome.BEING_PURGED)

/**
 * Puts the notebooks of a backup back on this device, with the merge of [merger]: what is newer
 * here stays, and nothing is deleted. It can be interrupted at any step: each page is complete or
 * as it was, and restoring the same file again does the rest.
 */
internal class BackupRestorer(
    private val dao: NotebookDao,
    private val assets: AssetRepository,
    private val merger: NotebookMerger,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * @param open gives the file from its start, several times
     * @param onChecked called once the whole file is checked, just before the first change
     * @throws BackupException if the backup is refused: then nothing was changed. After
     *   [onChecked], if the file cannot be read any more: what is restored stays.
     * @throws IOException if this device cannot be read or written, before or after [onChecked]
     */
    suspend fun restore(
        open: () -> InputStream,
        size: Long?,
        onChecked: suspend () -> Unit,
        onProgress: (BackupProgress) -> Unit,
    ): RestoreReport =
        withContext(dispatcher) {
            val context = currentCoroutineContext()
            onProgress(BackupProgress())
            val backup =
                checkBackup(open) { count ->
                    context.ensureActive()
                    onProgress(BackupProgress(BackupStep.CHECKING, count, size ?: 0))
                }
            // The last moment to stop without any change.
            context.ensureActive()
            onChecked()
            BackupEntries(open, backup.manifest) { context.ensureActive() }
                .use { entries ->
                    // The purge of the trash must not take the assets before the pages use them.
                    assets.importAll { Restore(backup.manifest, entries, onProgress).run(this) }
                }
        }

    /** One restore. */
    private inner class Restore(
        private val manifest: Manifest,
        private val entries: BackupEntries,
        private val onProgress: (BackupProgress) -> Unit,
    ) {
        private val notes = ArrayList<BackupNote>()
        private var failure: IOException? = null
        private var donePages = 0L

        /** The assets that the pages of the notebook being merged show, in the backup. */
        private val shown = HashSet<AssetHash>()
        private val pageCount = manifest.notebooks.sumOf { it.pages.size }.toLong()

        suspend fun run(importer: AssetImporter): RestoreReport {
            importAssets(importer)
            val restoredAt = now()
            val inBackup = manifest.notebooks.mapTo(HashSet()) { it.notebook.id }
            for (saved in manifest.notebooks) {
                currentCoroutineContext().ensureActive()
                restore(saved, inBackup, restoredAt)
            }
            return RestoreReport(
                manifest.notebooks.size,
                notes.sortedBy { it.kind },
                failure?.toBackupError(),
            )
        }

        private suspend fun restore(saved: SavedNotebook, inBackup: Set<UUID>, restoredAt: Long) {
            val pagesBefore = donePages
            while (true) {
                // Again for each one: the user can delete some meanwhile.
                val device = deviceNotebooks()
                val id = restoredId(saved.notebook, device, inBackup)
                val isLive = device.present[id] == NotebookPresence.LIVE
                shown.clear()
                donePages = pagesBefore
                val result = merger.merge(copyOf(saved, id, isLive, restoredAt))
                // Purged meanwhile: it has a mark now, so the next try has another ID.
                if (result.notebook in PURGED_MEANWHILE) continue
                report(saved, id, result, wasLive = isLive)
                return stopIfUseless(result)
            }
        }

        /** What cannot be imported does not stop the ink: the pages say that they miss it. */
        private suspend fun importAssets(importer: AssetImporter) {
            val hashes = manifest.assets
            var isFull = false
            hashes.forEachIndexed { index, hash ->
                // The others would fail too, after as many writes. Those already here are kept.
                if (isFull && assets.find(hash) == null) return@forEachIndexed
                onProgress(
                    BackupProgress(
                        BackupStep.RESTORING_ASSETS,
                        index.toLong(),
                        hashes.size.toLong(),
                    ),
                )
                try {
                    importer.import({ entries.open(assetEntry(hash)) }, hash)
                } catch (e: BackupException) {
                    throw e
                } catch (e: IOException) {
                    failure = e
                    if (e.isDiskFull()) isFull = true
                }
            }
        }

        /** The marks after the rows: a notebook purged in between is in one of them at least. */
        private suspend fun deviceNotebooks(): DeviceNotebooks = withIOExceptions {
            val (purging, present) = dao.allNotebooks().partition { it.deletedAt == PURGE_STARTED }
            DeviceNotebooks(
                present.associate {
                    it.id to
                        if (it.deletedAt == null) NotebookPresence.LIVE
                        else NotebookPresence.TRASHED
                },
                // A purge that version 1 started has no mark before the purge of the start.
                purging.mapTo(HashSet()) { it.id } + dao.purgedNotebooks(),
            )
        }

        private fun copyOf(saved: SavedNotebook, id: UUID, isLive: Boolean, restoredAt: Long) =
            NotebookCopy(
                // The deletion of a notebook says nothing of its copy, which the user still has.
                if (isLive && id != saved.notebook.id) {
                    saved.notebook.copy(id = id, deletedAt = null)
                } else {
                    saved.notebook.copy(id = id)
                },
                saved.pages.map { copyOf(it, id) },
                // After all its ink and its deletion, even with the clock of this device behind:
                // else the next merge would see newer ink and take it out of the trash.
                trashedAt =
                    maxOf(
                        restoredAt,
                        manifest.header.createdAt,
                        saved.notebook.deletedAt ?: Long.MIN_VALUE,
                    ),
                repairsPages = true,
            )

        private fun copyOf(saved: SavedPage, notebookId: UUID): PageCopy {
            val page = saved.page
            val isCopy = page.notebookId != notebookId
            return PageCopy(
                page.inNotebook(notebookId),
                readDamagedFiles = { damagedFilesOf(page.id) },
                assets = saved.assets,
            ) {
                onProgress(BackupProgress(BackupStep.RESTORING_PAGES, donePages++, pageCount))
                val name = pageEntry(page.id)
                val content =
                    when {
                        saved.isUnreadable -> PageStrokes(emptyList(), ReadOnlyReason.UNREADABLE)
                        name in manifest.entries -> readPageFile(entries.read(name), page.id)
                        else -> PageStrokes(emptyList())
                    }
                if (page.deletedAt == null) {
                    page.source?.let { shown += it.hash }
                    content.images.filter { it.deletedAt == null }.mapTo(shown) { it.assetHash }
                }
                if (!isCopy) content
                else
                    content.copy(
                        strokes = content.strokes.map { it.inCopy(notebookId) },
                        images = content.images.map { it.inCopy(notebookId) },
                    )
            }
        }

        private fun damagedFilesOf(pageId: UUID): List<DamagedFile> =
            PageFileKind.entries.mapNotNull { kind ->
                val name = damagedPageEntry(pageId, kind)
                if (name in manifest.entries) DamagedFile(kind, entries.read(name)) else null
            }

        /** The next pages would fail too. Another failure can be that of one page only. */
        private fun stopIfUseless(result: NotebookMergeResult) {
            for (outcome in result.pages.values) {
                val cause = (outcome as? PageOutcome.Failed)?.cause ?: continue
                if (cause is BackupException || cause.isDiskFull()) throw cause
                failure = cause
            }
        }

        private suspend fun report(
            saved: SavedNotebook,
            id: UUID,
            result: NotebookMergeResult,
            wasLive: Boolean,
        ) {
            val title = saved.notebook.title
            fun note(kind: BackupNoteKind, count: Int) {
                if (count > 0) notes += BackupNote(kind, title, count)
            }
            fun countPages(isCounted: (PageOutcome) -> Boolean) =
                result.pages.values.count(isCounted)

            // Unreadable, or with a cut journal whose readable part only is restored.
            note(
                BackupNoteKind.DAMAGED_IN_BACKUP,
                saved.pages.count { (page) ->
                    val outcome = result.pages[page.inNotebook(id).id]
                    (outcome is PageOutcome.NotReadable && !outcome.isHere) ||
                        damagedPageEntry(page.id, PageFileKind.JOURNAL) in manifest.entries
                },
            )
            note(
                BackupNoteKind.NOT_READABLE_HERE,
                countPages { it is PageOutcome.NotReadable && it.isHere },
            )
            note(
                BackupNoteKind.NOT_WRITTEN,
                countPages { it is PageOutcome.Failed || it == PageOutcome.InAnotherNotebook },
            )
            note(
                BackupNoteKind.MISSING_ASSETS,
                result.missingAssets.count { it in shown && isMissing(it) },
            )
            note(BackupNoteKind.REPAIRED_PAGES, result.repairedPages.size)
            val isWaiting =
                result.notebook == NotebookOutcome.WAITS_FOR_CLOSE ||
                    PageOutcome.WaitsForClose in result.pages.values
            note(BackupNoteKind.WAITS_FOR_CLOSE, if (isWaiting) 1 else 0)
            // One that the backup had in the trash is back there: not news either.
            val isBackAsCopy = id != saved.notebook.id && saved.notebook.deletedAt == null
            note(BackupNoteKind.BACK_AS_COPY, if (isBackAsCopy) 1 else 0)
            val isTrashed = wasLive && withIOExceptions { dao.notebook(id) }?.deletedAt != null
            note(BackupNoteKind.MOVED_TO_TRASH, if (isTrashed) 1 else 0)
            val isRefused = result.notebook == NotebookOutcome.DELETION_REFUSED
            note(BackupNoteKind.DELETION_REFUSED, if (isRefused) 1 else 0)
            reportHiddenInk(saved, id, result, ::note)
        }

        /**
         * Only what the user would expect to see again: ink that shows in the backup. What was
         * already deleted, or already cut, then is not news.
         */
        private suspend fun reportHiddenInk(
            saved: SavedNotebook,
            id: UUID,
            result: NotebookMergeResult,
            note: (BackupNoteKind, Int) -> Unit,
        ) {
            var deleted = 0
            var cut = 0
            for ((page) in saved.pages) {
                val pageId = page.inNotebook(id).id
                val hidden = result.hiddenInk[pageId] ?: continue
                if (page.deletedAt != null) continue
                if (HiddenInk.ON_DELETED_PAGE in hidden) {
                    deleted++
                } else if (HiddenInk.PAST_THE_EDGE in hidden) {
                    val row = withIOExceptions { dao.page(pageId) } ?: continue
                    val isSamePaper =
                        row.widthMm == page.size.widthMm && row.heightMm == page.size.heightMm
                    if (!isSamePaper) cut++
                }
            }
            note(BackupNoteKind.STILL_DELETED_PAGES, deleted)
            note(BackupNoteKind.CUT_PAGES, cut)
        }

        /** Several pages can miss it, and another notebook can have brought it. */
        private suspend fun isMissing(hash: AssetHash): Boolean = assets.find(hash) == null
    }
}
