package com.anvret.androidnotes.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.anvret.androidnotes.model.AssetHash
import java.util.UUID

/**
 * Says that a page uses an asset, in its source or in one of its images, deleted ones included (ADR
 * 0004). The row is added before the page uses the asset, and only goes away with the page.
 */
@Entity(
    tableName = "page_asset",
    primaryKeys = ["pageId", "hash"],
    foreignKeys =
        [
            ForeignKey(
                entity = PageEntity::class,
                parentColumns = ["id"],
                childColumns = ["pageId"],
                // Like the pages of a notebook: only the trash purge deletes a page row.
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index("hash")],
)
data class PageAssetEntity(
    val pageId: UUID,
    /** An [AssetHash]. */
    val hash: String,
)
