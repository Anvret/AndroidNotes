package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * The notebooks and the metadata of their pages.
 *
 * Every function and flow fails with a [java.io.IOException] when the storage cannot be read or
 * written, for example when the disk is full.
 */
interface NotebookRepository {
    /**
     * The notebooks out of the trash, the most recently modified first. Page actions count,
     * although they leave [Notebook.updatedAt] as it is.
     */
    val notebooks: Flow<List<Notebook>>

    /** The notebooks in the trash that can be restored, the last deleted first. */
    val trashedNotebooks: Flow<List<Notebook>>

    /** The pages of a notebook in order, without the deleted ones. */
    fun pages(notebookId: UUID): Flow<List<Page>>

    /** Creates a notebook with one page, in the default format and background. */
    suspend fun createNotebook(
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
    ): Notebook

    /** Does nothing if the notebook is in the trash. */
    suspend fun renameNotebook(id: UUID, title: String)

    /** Moves the notebook to the trash. Its pages are left as they are. */
    suspend fun deleteNotebook(id: UUID)

    /**
     * Takes the notebook out of the trash, with the pages it had. Does nothing once its purge has
     * started.
     */
    suspend fun restoreNotebook(id: UUID)

    // Page actions. Each one is done completely or not at all, even if the caller is cancelled, and
    // returns the edit that undoes and redoes it. They fail with a [PageActionException] when the
    // page or its notebook is missing or deleted.

    /** Adds a page at the end of a notebook, in its default format and background. */
    suspend fun appendPage(notebookId: UUID): PageEdit

    /** Adds a page before another, in the default format and background of the notebook. */
    suspend fun insertPageBefore(pageId: UUID): PageEdit

    /** Adds a page after another, in the default format and background of the notebook. */
    suspend fun insertPageAfter(pageId: UUID): PageEdit

    /**
     * Adds a copy of a page after it, with its source and copies of its strokes and images. The new
     * page is visible only once they are on disk. Fails if some of them cannot be read.
     */
    suspend fun duplicatePage(pageId: UUID): PageEdit

    suspend fun deletePage(pageId: UUID): PageEdit

    /**
     * Deletes the pages at the end of the notebook that never received ink, from the last one back,
     * but never the first page, an imported one, nor one that uses an asset. Returns the deletions,
     * last page first, empty if there was nothing to delete. To call once the user can no longer
     * draw on the pages.
     */
    suspend fun deleteEmptyLastPages(notebookId: UUID): List<PageEdit>

    /**
     * Moves a page right after [afterPageId], a page of the same notebook, or to the start if it is
     * null. Returns null if the page is already there.
     */
    suspend fun movePage(pageId: UUID, afterPageId: UUID?): PageEdit?

    /** Returns null if the page already has this background. Fails if the page was imported. */
    suspend fun setPageBackground(pageId: UUID, background: PageBackground): PageEdit?

    /**
     * Returns null if the page already has this format, one of [PageFormat.PRESETS]. Fails if the
     * page was imported or has received ink.
     */
    suspend fun setPageFormat(
        pageId: UUID,
        format: PageFormat,
        orientation: PageOrientation,
    ): PageEdit?

    /**
     * Redoes [edit], or undoes it when given [PageEdit.reversed]. The format stays as it is if the
     * page shows ink: it would be cut. That ink comes from a merge, because the history undoes the
     * strokes drawn since a format change before the change itself. Returns the page as it is saved
     * now.
     */
    suspend fun applyPageEdit(edit: PageEdit): Page
}
