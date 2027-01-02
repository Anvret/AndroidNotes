package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import java.io.IOException
import java.util.UUID

/**
 * Merges notebooks that come from elsewhere, a backup or another device, into those of this device
 * (ADR 0006 and 0007). The rules are in `data/merge/MergeRules.kt`.
 *
 * Merging the same copy again changes nothing, and copies can come in any order. After a failure,
 * or if the app was killed at any moment, nothing is lost: merge the same copy again to finish.
 */
interface NotebookMerger {
    /**
     * Merges [copy] into the notebook with the same ID, or adds it if this device does not have it.
     * What is only on this device stays. Pages that could not be merged do not stop the others: see
     * the result.
     *
     * To call inside [AssetRepository.importAll], once the assets of the copy are imported: the
     * purge could otherwise delete them before a page uses them. An asset that could not be
     * imported does not stop the ink, see [NotebookMergeResult.missingAssets].
     *
     * A notebook that was purged here, or whose purge mark was received, never comes back with its
     * ID: nothing is merged. A restore gives it new IDs first.
     *
     * @throws IOException if the storage fails for the notebook itself
     */
    suspend fun merge(copy: NotebookCopy): NotebookMergeResult

    /**
     * Deletes a notebook of this device for good, trash included, because it was purged elsewhere.
     * The mark is kept, even for a notebook that this device never had: a copy of it that comes
     * later is not added.
     *
     * @return [NotebookOutcome.PURGED], or [NotebookOutcome.WAITS_FOR_CLOSE]
     * @throws IOException if it could not be deleted entirely. Like any purge, it goes on at the
     *   next start of the app.
     */
    suspend fun applyPurgeMark(notebookId: UUID): NotebookOutcome
}

/** A notebook as a backup or another device has it. */
class NotebookCopy(
    val notebook: Notebook,
    /** All its pages, the deleted ones included. */
    val pages: List<PageCopy>,
    /** The copy comes with a purge mark for this notebook. It beats everything, and is kept. */
    val isPurged: Boolean = false,
    /**
     * For a restore: when the copy puts the notebook in the trash of this device, it is as if it
     * had been deleted at this time. With its real date, it could be purged at the next start. The
     * same if it is there already, for longer than [TRASH_RETENTION].
     */
    val trashedAt: Long? = null,
    /**
     * For a restore: a page of this device whose file is damaged is replaced by that of the copy
     * ([StrokeRepository.replaceDamaged]). And a page that this device does not have, unreadable in
     * the copy without any of its files, gets its row all the same, without ink.
     */
    val repairsPages: Boolean = false,
)

/**
 * A page of a [NotebookCopy].
 *
 * @property read gives the strokes and the images, the deleted ones included, when their turn comes
 *   so that a single page is in memory. For a page file,
 *   [com.anvret.androidnotes.data.strokes.readPageFile] does it.
 * @property readDamagedFiles gives the files of a page that [read] says cannot be read, as they
 *   are. If this device has nothing of the page, it gets it as unreadable as it is there.
 * @property assets the assets that the page uses besides its source and the images that [read]
 *   gives: they are registered for it too, so that the purge keeps them. Those of a page that
 *   cannot be read are only known from here.
 */
class PageCopy(
    val page: Page,
    val readDamagedFiles: suspend () -> List<DamagedFile> = { emptyList() },
    val assets: Set<AssetHash> = emptySet(),
    val read: suspend () -> PageStrokes,
)

data class NotebookMergeResult(
    val notebook: NotebookOutcome,
    /** One for each page of the copy, by ID. Empty if [notebook] says that nothing was merged. */
    val pages: Map<UUID, PageOutcome> = emptyMap(),
    /**
     * The assets that merged pages use and whose file is not on this device. Once imported, nothing
     * else has to be done: the pages are already registered as their users.
     */
    val missingAssets: Set<AssetHash> = emptySet(),
    /**
     * The merged pages, by ID, that have ink which does not show, although nobody erased it. It is
     * in the page file: nothing is lost, but the user should be told. A page deleted on purpose
     * with its ink is there too, each time it is merged.
     */
    val hiddenInk: Map<UUID, Set<HiddenInk>> = emptyMap(),
    /** The damaged pages of this device that the copy replaced, see [NotebookCopy.repairsPages]. */
    val repairedPages: Set<UUID> = emptySet(),
) {
    /** Whether merging the same copy again would change nothing. */
    val isComplete: Boolean
        get() =
            (notebook == NotebookOutcome.MERGED || notebook == NotebookOutcome.PURGED) &&
                pages.values.all { it == PageOutcome.Merged }
}

enum class NotebookOutcome {
    MERGED,

    /** The notebook is gone, or already was: it has a purge mark. Nothing was merged. */
    PURGED,

    /** Nothing was merged: the purge of the notebook has started, here or in the copy. */
    BEING_PURGED,

    /**
     * The notebook is on screen: its pages are merged, but its deletion or its purge waits. Merge
     * again once it is closed.
     */
    WAITS_FOR_CLOSE,

    /**
     * The copy says that the notebook is deleted, but some of its ink could not be read, here or in
     * the copy, and may be newer. The row of this device is left as it was, out of the trash.
     */
    DELETION_REFUSED,
}

/** Why ink that is not deleted does not show. */
enum class HiddenInk {
    /** The page is deleted. Restoring it, or writing on it elsewhere, shows its ink. */
    ON_DELETED_PAGE,

    /**
     * It is past the edge of the page, but showed on the paper that one of the copies had. Or all
     * of a stroke is past the edge, whatever the copies say: each merge finds that again.
     */
    PAST_THE_EDGE,
}

sealed interface PageOutcome {
    data object Merged : PageOutcome

    /**
     * One side cannot be read, or comes from a newer version of the app. The page and its files are
     * left exactly as they were.
     *
     * @property isHere whether it is the page of this device, and not that of the copy
     */
    data class NotReadable(val reason: ReadOnlyReason, val isHere: Boolean) : PageOutcome

    /** Left as it was: a page with this ID belongs to another notebook. */
    data object InAnotherNotebook : PageOutcome

    /** The ink is merged, but the page is on screen: its deleted row waits for the next merge. */
    data object WaitsForClose : PageOutcome

    /** The storage failed. The page keeps what it had, maybe with a part of what is new. */
    data class Failed(val cause: IOException) : PageOutcome
}
