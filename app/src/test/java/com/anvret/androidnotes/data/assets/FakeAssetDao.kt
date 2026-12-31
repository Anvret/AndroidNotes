package com.anvret.androidnotes.data.assets

import com.anvret.androidnotes.data.AssetDao
import com.anvret.androidnotes.data.PageAssetEntity
import java.util.UUID

/** Keeps the rows in memory. */
class FakeAssetDao : AssetDao {
    val rows = mutableSetOf<PageAssetEntity>()

    /** The `sourceHash` of the pages. */
    val sourceHashes = mutableSetOf<String>()
    val notebooks = mutableListOf<UUID>()

    var beforeIsUsed: suspend () -> Unit = {}

    override suspend fun insert(pageAsset: PageAssetEntity) {
        rows += pageAsset
    }

    override suspend fun isUsed(hash: String): Boolean {
        beforeIsUsed()
        return rows.any { it.hash == hash } || hash in sourceHashes
    }

    override suspend fun notebookIds(): List<UUID> = notebooks.toList()
}
