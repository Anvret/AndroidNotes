package com.anvret.androidnotes.data

import androidx.room.Dao
import androidx.room.Query
import java.util.UUID

/**
 * The purge of the trash. A notebook whose purge has started has `deletedAt = 0`: this survives a
 * restart, and such a notebook can neither be listed nor restored, as some files may be gone.
 */
@Dao
interface TrashDao {
    /** Starts the purge of the notebooks in the trash since before [deletedBefore]. */
    @Query(
        "UPDATE notebook SET deletedAt = 0, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE deletedAt > 0 AND deletedAt < :deletedBefore",
    )
    suspend fun startPurge(deletedBefore: Long, now: Long)

    /** Starts the purge of a notebook, even if it is not in the trash. */
    @Query(
        "UPDATE notebook SET deletedAt = 0, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE id = :id AND (deletedAt IS NULL OR deletedAt > 0)",
    )
    suspend fun startPurgeOf(id: UUID, now: Long)

    @Query("SELECT id FROM notebook WHERE deletedAt = 0") suspend fun notebooksToPurge(): List<UUID>

    /** All the pages of a notebook, the deleted ones included. */
    @Query("SELECT id FROM page WHERE notebookId = :notebookId")
    suspend fun pageIds(notebookId: UUID): List<UUID>

    /** Deletes the row of a notebook whose purge has started, and those of its pages with it. */
    @Query("DELETE FROM notebook WHERE id = :id AND deletedAt = 0")
    suspend fun deleteNotebook(id: UUID)
}
