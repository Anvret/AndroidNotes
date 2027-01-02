package com.anvret.androidnotes.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import java.util.UUID

/** Which assets are used, and so must be kept. */
@Dao
interface AssetDao {
    /** Does nothing if the row is already there. Fails if the page does not exist. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(pageAsset: PageAssetEntity)

    /**
     * Tells whether a page uses the asset, deleted pages and notebooks in the trash included. A
     * source should always have its `page_asset` row, but a file is never deleted on that alone.
     */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM page_asset WHERE hash = :hash) " +
            "OR EXISTS(SELECT 1 FROM page WHERE sourceHash = :hash)",
    )
    suspend fun isUsed(hash: String): Boolean

    /** All the notebooks, those in the trash included. */
    @Query("SELECT id FROM notebook") suspend fun notebookIds(): List<UUID>
}
