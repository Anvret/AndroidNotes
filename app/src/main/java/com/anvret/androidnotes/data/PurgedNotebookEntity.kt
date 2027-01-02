package com.anvret.androidnotes.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * The purge mark of a notebook: it was deleted for good, here or on another device (ADR 0006 and
 * 0007). It is never removed, and no notebook comes back with this ID.
 */
@Entity(tableName = "purged_notebook")
data class PurgedNotebookEntity(
    /** Not a foreign key: the row of the notebook goes away. */
    @PrimaryKey val notebookId: UUID,
    /** When this device started the purge, or received the mark. */
    val purgedAt: Long,
)
