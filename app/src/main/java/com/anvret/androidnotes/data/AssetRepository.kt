package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.AssetHash
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * The imported files, PDFs and images, each stored once under its hash (ADR 0004).
 *
 * An asset is kept as long as a page uses it, deleted pages and notebooks in the trash included.
 * The order is always: the file, then the row that says a page uses it, then the page or the image
 * that shows it. Every function fails with a [java.io.IOException] when the storage does.
 */
interface AssetRepository {
    /**
     * Runs [block], which stores as many files as it wants with [AssetImporter.import] and must
     * save that pages use them, with [addToPage] or by inserting the pages with their assets. The
     * purge deletes none of them before [block] has returned. After that, it can delete at any time
     * those that no page uses.
     *
     * If it fails or is cancelled, at worst files that nothing uses are left for [deleteUnused].
     *
     * @return what [block] returned
     */
    suspend fun <T> importAll(block: suspend AssetImporter.() -> T): T

    /** Stores one file, then calls [use] with its hash to save that a page uses it: [importAll]. */
    suspend fun <T> import(
        open: () -> InputStream,
        expected: AssetHash? = null,
        use: suspend (AssetHash) -> T,
    ): T = importAll { use(import(open, expected)) }

    /**
     * Says that an existing page uses an asset, before one of its images does. Nothing has to say
     * when it no longer does: undo can bring the image back. Fails if the page or the file of the
     * asset is missing, for example when the asset comes from a notebook purged since.
     */
    suspend fun addToPage(pageId: UUID, hash: AssetHash)

    /**
     * The same for a page that comes from elsewhere, whose assets may be missing: their files are
     * then kept as soon as they are imported.
     *
     * @return those of [hashes] whose file is missing
     */
    suspend fun addAllToPage(pageId: UUID, hashes: Set<AssetHash>): Set<AssetHash>

    /** Returns the file of an asset, complete and never changed, or null if it is missing. */
    suspend fun find(hash: AssetHash): File?

    /**
     * Deletes the assets that no page uses, and what interrupted imports left. Only for the purge
     * of the trash. After a failure, it can be called again.
     */
    suspend fun deleteUnused()
}

/** Only works inside the [AssetRepository.importAll] that gave it. */
fun interface AssetImporter {
    /**
     * Stores the file that [open] reads and returns its hash, once it is complete.
     *
     * @param expected fails, and stores nothing, if the file has another hash. If this asset is
     *   already there and is good, nothing is read from [open] nor written: it is only kept from
     *   the purge like the others.
     */
    suspend fun import(open: () -> InputStream, expected: AssetHash?): AssetHash
}
