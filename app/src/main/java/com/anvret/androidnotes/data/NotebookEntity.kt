package com.anvret.androidnotes.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.util.UUID

/** The row of a [Notebook]. Room stores enums by name. */
@Entity(tableName = "notebook")
data class NotebookEntity(
    @PrimaryKey val id: UUID,
    val title: String,
    val defaultFormat: PageFormat,
    val defaultOrientation: PageOrientation,
    val defaultBackground: PageBackground,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val deviceId: UUID,
)

fun NotebookEntity.toModel() =
    Notebook(
        id = id,
        title = title,
        defaultFormat = defaultFormat,
        defaultOrientation = defaultOrientation,
        defaultBackground = defaultBackground,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        deviceId = deviceId,
    )

fun Notebook.toEntity() =
    NotebookEntity(
        id = id,
        title = title,
        defaultFormat = defaultFormat,
        defaultOrientation = defaultOrientation,
        defaultBackground = defaultBackground,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        deviceId = deviceId,
    )
