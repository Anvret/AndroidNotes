package com.anvret.androidnotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** Every update makes `updatedAt` increase, even if the clock went back: the newest one wins. */
@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebook WHERE deletedAt IS NULL ORDER BY updatedAt DESC, id")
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
}
