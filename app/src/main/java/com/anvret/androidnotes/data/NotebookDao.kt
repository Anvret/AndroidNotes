package com.anvret.androidnotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** Every update makes `updatedAt` increase, even if the clock went back: the newest one wins. */
@Dao
interface NotebookDao {
    /** A change to a page, its deletion included, also counts as a change to its notebook. */
    @Query(
        "SELECT * FROM notebook WHERE deletedAt IS NULL ORDER BY MAX(updatedAt, COALESCE(" +
            "(SELECT MAX(page.updatedAt) FROM page WHERE page.notebookId = notebook.id), 0" +
            ")) DESC, id",
    )
    fun notebooks(): Flow<List<NotebookEntity>>

    /** Without those whose purge has started, see [TrashDao]. */
    @Query("SELECT * FROM notebook WHERE deletedAt > 0 ORDER BY deletedAt DESC, id")
    fun trashedNotebooks(): Flow<List<NotebookEntity>>

    @Query(
        "SELECT * FROM page WHERE notebookId = :notebookId AND deletedAt IS NULL " +
            "ORDER BY orderKey, id",
    )
    fun pages(notebookId: UUID): Flow<List<PageEntity>>

    /** Inserts both in one transaction. */
    @Insert suspend fun insert(notebook: NotebookEntity, firstPage: PageEntity)

    @Query(
        "UPDATE notebook SET title = :title, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE id = :id AND deletedAt IS NULL",
    )
    suspend fun rename(id: UUID, title: String, now: Long)

    /** A notebook already in the trash keeps its date, and so its 30 days. */
    @Query(
        "UPDATE notebook SET deletedAt = :now, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE id = :id AND deletedAt IS NULL",
    )
    suspend fun delete(id: UUID, now: Long)

    /** Does nothing once the purge has started: some files may be gone. */
    @Query(
        "UPDATE notebook SET deletedAt = NULL, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE id = :id AND deletedAt > 0",
    )
    suspend fun restore(id: UUID, now: Long)

    // The page actions. They read, then write: only RoomNotebookRepository calls them, one action
    // at a time, and it makes updatedAt increase.

    @Query("SELECT * FROM notebook WHERE id = :id") suspend fun notebook(id: UUID): NotebookEntity?

    @Query("SELECT * FROM page WHERE id = :id") suspend fun page(id: UUID): PageEntity?

    /** The pages of a notebook in order, the deleted ones included. */
    @Query("SELECT * FROM page WHERE notebookId = :notebookId ORDER BY orderKey, id")
    suspend fun allPages(notebookId: UUID): List<PageEntity>

    /** Tells whether the page uses an asset, or did. */
    @Query("SELECT EXISTS(SELECT 1 FROM page_asset WHERE pageId = :pageId)")
    suspend fun hasAssets(pageId: UUID): Boolean

    /** Inserts the page and the assets it uses in one transaction. */
    @Insert suspend fun insertPage(page: PageEntity, assets: List<PageAssetEntity>)

    // The backup and the restore.

    /** All of them, those in the trash or being purged included. */
    @Query("SELECT * FROM notebook ORDER BY createdAt, id")
    suspend fun allNotebooks(): List<NotebookEntity>

    /** The hashes of the assets that a page uses, or used. */
    @Query("SELECT hash FROM page_asset WHERE pageId = :pageId ORDER BY hash")
    suspend fun assetsOf(pageId: UUID): List<String>

    /** The IDs of all the purge marks. */
    @Query("SELECT notebookId FROM purged_notebook") suspend fun purgedNotebooks(): List<UUID>

    // The merge.

    /** Whether the notebook has a purge mark. */
    @Query("SELECT EXISTS(SELECT 1 FROM purged_notebook WHERE notebookId = :id)")
    suspend fun isPurged(id: UUID): Boolean

    @Insert suspend fun insertNotebook(notebook: NotebookEntity)

    /**
     * Replaces the row of a notebook, only if nothing changed it since it had [seenUpdatedAt].
     * Returns the number of rows changed. Unlike the other updates, takes `updatedAt` as given.
     */
    @Query(
        "UPDATE notebook SET title = :title, defaultFormat = :defaultFormat, " +
            "defaultOrientation = :defaultOrientation, defaultBackground = :defaultBackground, " +
            "createdAt = :createdAt, updatedAt = :updatedAt, deletedAt = :deletedAt, " +
            "deviceId = :deviceId WHERE id = :id AND updatedAt = :seenUpdatedAt",
    )
    suspend fun replaceNotebook(
        id: UUID,
        seenUpdatedAt: Long,
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?,
        deviceId: UUID,
    ): Int

    /** Returns the number of rows changed: 0 if the page does not exist. */
    @Update suspend fun updatePage(page: PageEntity): Int
}
