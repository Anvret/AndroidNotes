package com.anvret.androidnotes.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID

/** The row of a [Page]. Room stores enums by name. */
@Entity(
    tableName = "page",
    foreignKeys =
        [
            ForeignKey(
                entity = NotebookEntity::class,
                parentColumns = ["id"],
                childColumns = ["notebookId"],
                // Only the trash purge deletes a notebook row, and it takes the pages with it.
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index("notebookId")],
)
data class PageEntity(
    @PrimaryKey val id: UUID,
    val notebookId: UUID,
    val orderKey: String,
    val format: PageFormat,
    val orientation: PageOrientation,
    val background: PageBackground,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val deviceId: UUID,
)

fun PageEntity.toModel() =
    Page(
        id = id,
        notebookId = notebookId,
        orderKey = FractionalIndex(orderKey),
        format = format,
        orientation = orientation,
        background = background,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        deviceId = deviceId,
    )

fun Page.toEntity() =
    PageEntity(
        id = id,
        notebookId = notebookId,
        orderKey = orderKey.value,
        format = format,
        orientation = orientation,
        background = background,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        deviceId = deviceId,
    )
