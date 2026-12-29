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
    /** The notebooks out of the trash, the most recently modified first. */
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
}
