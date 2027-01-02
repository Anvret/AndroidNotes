package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AssetHash
import java.io.File
import java.io.IOException
import java.util.UUID

/** Keeps the assets in memory: a hash is the length and the first bytes of its file. */
class FakeAssetRepository : AssetRepository {
    val stored = mutableListOf<AssetHash>()

    /** The rows: which page uses which asset. */
    val rows = mutableListOf<Pair<UUID, AssetHash>>()

    /** The files, for [find]. */
    val files = mutableMapOf<AssetHash, File>()

    /** While set, storing a file fails with it. */
    var failure: IOException? = null

    /** The imports that are not over: their files are safe from the purge. */
    var held = 0
        private set

    override suspend fun <T> importAll(block: suspend AssetImporter.() -> T): T {
        held++
        try {
            return block { open, expected ->
                val bytes = open().use { it.readBytes() }
                failure?.let { throw it }
                val start = bytes.take(4).joinToString("") { "%02x".format(it) }
                (expected ?: AssetHash(start.padEnd(56, '0') + "%08x".format(bytes.size))).also {
                    stored += it
                }
            }
        } finally {
            held--
        }
    }

    override suspend fun addToPage(pageId: UUID, hash: AssetHash) {
        failure?.let { throw it }
        if (hash !in stored) throw IOException("Asset $hash is missing")
        val isUsed = rows.any { it.second == hash }
        check(held > 0 || isUsed) { "The purge could delete it" }
        rows += pageId to hash
    }

    override suspend fun addAllToPage(pageId: UUID, hashes: Set<AssetHash>): Set<AssetHash> {
        failure?.let { throw it }
        for (hash in hashes) rows += pageId to hash
        return hashes.filterTo(LinkedHashSet()) { it !in stored }
    }

    override suspend fun find(hash: AssetHash): File? = files[hash]

    override suspend fun deleteUnused() = Unit
}
