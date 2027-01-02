package com.anvret.androidnotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.util.UUID

/** The `deletedAt` of a notebook whose purge has started, see [TrashDao]. */
internal const val PURGE_STARTED = 0L

/**
 * The purge of the trash. A notebook whose purge has started has `deletedAt = 0`: this survives a
 * restart, and such a notebook can neither be listed nor restored, as some files may be gone.
 *
 * Its purge mark ([PurgedNotebookEntity]) is written in the transaction that starts the purge, the
 * step that cannot be undone: a notebook is never gone without its mark.
 */
@Dao
interface TrashDao {
    /** Starts the purge of the notebooks in the trash since before [deletedBefore]. */
    @Transaction
    suspend fun startPurge(deletedBefore: Long, now: Long) {
        setPurgeStarted(deletedBefore, now)
        markStartedPurges(now)
    }

    /**
     * Starts the purge of a notebook, even if it is not in the trash. One that this device does not
     * have only gets its mark.
     */
    @Transaction
    suspend fun startPurgeOf(id: UUID, now: Long) {
        setPurgeStartedOf(id, now)
        markStartedPurges(now)
        insertMark(PurgedNotebookEntity(id, now))
    }

    /** Only for [startPurge]. */
    @Query(
        "UPDATE notebook SET deletedAt = 0, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE deletedAt > 0 AND deletedAt < :deletedBefore",
    )
    suspend fun setPurgeStarted(deletedBefore: Long, now: Long)

    /** Only for [startPurgeOf]. */
    @Query(
        "UPDATE notebook SET deletedAt = 0, updatedAt = MAX(:now, updatedAt + 1) " +
            "WHERE id = :id AND (deletedAt IS NULL OR deletedAt > 0)",
    )
    suspend fun setPurgeStartedOf(id: UUID, now: Long)

    /**
     * Also marks the purges that version 1 of the database started and did not finish. A mark
     * already there keeps its date.
     */
    @Query(
        "INSERT OR IGNORE INTO purged_notebook (notebookId, purgedAt) " +
            "SELECT id, :now FROM notebook WHERE deletedAt = 0",
    )
    suspend fun markStartedPurges(now: Long)

    /** Does nothing if the mark is already there. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMark(mark: PurgedNotebookEntity)

    @Query("SELECT id FROM notebook WHERE deletedAt = 0") suspend fun notebooksToPurge(): List<UUID>

    /** All the pages of a notebook, the deleted ones included. */
    @Query("SELECT id FROM page WHERE notebookId = :notebookId")
    suspend fun pageIds(notebookId: UUID): List<UUID>

    /**
     * Deletes the row of a notebook whose purge has started, and those of its pages with it. Never
     * one without its mark.
     */
    @Query(
        "DELETE FROM notebook WHERE id = :id AND deletedAt = 0 " +
            "AND id IN (SELECT notebookId FROM purged_notebook)",
    )
    suspend fun deleteNotebook(id: UUID)
}
