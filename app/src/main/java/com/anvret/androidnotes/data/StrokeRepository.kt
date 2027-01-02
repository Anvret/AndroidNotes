package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The strokes and the images of the pages, saved as described in ADR 0002. */
interface StrokeRepository {
    /**
     * The IDs of the pages with edits that could not be written, for example because the disk is
     * full. These edits are kept in memory and retried until they are saved.
     */
    val unsavedPages: StateFlow<Set<UUID>>

    /** Reads the content of [page], including the edits that are not on disk yet. */
    suspend fun load(page: Page): PageStrokes

    /**
     * Saves [edit] completely or not at all, in the order of the calls. Returns at once: the edit
     * is written in the background, and [unsavedPages] tells when that fails.
     */
    fun save(page: Page, edit: StrokeEdit)

    /**
     * Merges the journal of [page] into its page file, in the background. To call when the page is
     * unloaded or the app goes to the background. A failure loses nothing: the journal is kept.
     */
    fun compact(page: Page)

    /**
     * Tells whether [page] has received ink or an image, including the edits that are not on disk
     * yet. Those deleted since count too.
     *
     * @throws java.io.IOException if its files cannot be read
     */
    suspend fun hasInk(page: Page): Boolean

    /**
     * Writes all the [strokes] and [images] of [page], which has never received any. Unlike [save],
     * returns when they are on disk, and does not retry.
     *
     * @throws java.io.IOException if it fails. The page must then not be used.
     */
    suspend fun saveNewPage(
        page: Page,
        strokes: List<Stroke>,
        images: List<PageImage> = emptyList(),
    )

    /**
     * Merges into [page] what another copy of it has, by the rules of `data/merge/MergeRules.kt`,
     * and returns all that the page now has. It goes after every edit already given to [save],
     * those not on disk yet included. Unlike [save], returns when it is on disk, and does not
     * retry. The files do not change if there is nothing new.
     *
     * @throws java.io.IOException if it fails, or if the page is read-only. It keeps its content.
     */
    suspend fun merge(page: Page, copy: PageStrokes): PageStrokes

    /**
     * Reads the content of [page] for a backup, including the edits that are not on disk yet, and
     * the files that cannot be read entirely, as they are.
     */
    suspend fun loadForBackup(page: Page): StoredPage

    /**
     * Repairs a page whose file is damaged with another [copy] of it. The edits of its journal that
     * can be read are applied over the copy, and the damaged files are kept aside. Does the same as
     * [merge] if the page can be read.
     *
     * @throws java.io.IOException if it fails, or if a file comes from a newer version of the app.
     *   The page is then as it was, damaged.
     */
    suspend fun replaceDamaged(page: Page, copy: PageStrokes): PageStrokes

    /**
     * Writes the damaged files of a [page] that has none on this device, as they are: it is then as
     * unreadable here as it was where they come from.
     *
     * @throws java.io.IOException if it fails, or if the page has other files. It can be called
     *   again with the same files.
     */
    suspend fun saveDamagedPage(page: Page, files: List<DamagedFile>)

    /**
     * A text that changes each time the ink of [page] changes on disk: the current one, then every
     * new one. It stays the same after a restart, but a compaction can also change it.
     */
    fun inkVersions(page: Page): Flow<String>

    /**
     * Deletes the files of a notebook for good, and drops its edits that are not on disk yet: from
     * now on, nothing is written for this notebook. Only for the purge of the trash. After a
     * failure, it can be called again.
     */
    suspend fun deleteNotebook(notebookId: UUID)

    /**
     * Accepts writes again for a notebook that comes back from elsewhere after [deleteNotebook]. To
     * call once its purge has ended, before the first write. Only a safety: a purged notebook has a
     * mark, and never comes back with its ID.
     */
    fun allowNotebook(notebookId: UUID)
}

/** One undoable user action on the ink and the images of a page. */
data class StrokeEdit(
    val added: List<Stroke> = emptyList(),
    val deletionChanges: List<DeletionChange> = emptyList(),
    /**
     * The new state of each image that was added, changed or deleted (ADR 0005), made with
     * [PageImage.changedTo]. The page must be registered as a user of their assets before.
     */
    val images: List<PageImage> = emptyList(),
) {
    val isEmpty: Boolean
        get() = added.isEmpty() && deletionChanges.isEmpty() && images.isEmpty()
}

/** The new tombstone of a stroke that is already saved; a null [deletedAt] restores it. */
data class DeletionChange(val strokeId: UUID, val deletedAt: Long?, val updatedAt: Long) {
    /** Takes the state of [stroke], as returned by [Stroke.withDeletedAt]. */
    constructor(stroke: Stroke) : this(stroke.id, stroke.deletedAt, stroke.updatedAt)
}

/** What a page contains on disk. */
data class PageStrokes(
    /** In drawing order, deleted strokes included, because undo can restore them. */
    val strokes: List<Stroke>,
    /**
     * Why the page must not be edited, or null when it can be. The [strokes] and [images] of a
     * read-only page are only those that could be read.
     */
    val readOnly: ReadOnlyReason? = null,
    /** In drawing order, under all the strokes, deleted images included. */
    val images: List<PageImage> = emptyList(),
)

/** A page as a backup keeps it. */
class StoredPage(
    val content: PageStrokes,
    /**
     * Its files that cannot be read entirely. Also there, although the [content] is not read-only,
     * for a journal cut at a damaged edit.
     */
    val damagedFiles: List<DamagedFile>,
    /** The disk did not give back all the [damagedFiles]: what they hold is unknown. */
    val hasLostFiles: Boolean = false,
)

/** The bytes of a file of a page, whatever they are worth. */
class DamagedFile(val kind: PageFileKind, val bytes: ByteArray)

enum class PageFileKind(val extension: String) {
    PAGE("pb"),
    JOURNAL("journal"),
}

enum class ReadOnlyReason {
    /** A file of the page is damaged. */
    UNREADABLE,
    /** A file of the page was written by a newer version of the app. */
    NEWER_VERSION,
}
