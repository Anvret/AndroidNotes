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
     * Stores the file that [open] reads, then calls [use] with its hash. [use] must save that a
     * page uses the asset, with [addToPage] or by inserting the page: once it has returned, an
     * asset that no page uses can be deleted at any time. Until then it cannot.
     *
     * If it fails or is cancelled, at worst a file that nothing uses is left for [deleteUnused].
     *
     * @param expected fails, and stores nothing, if the file has another hash
     * @return what [use] returned
     */
    suspend fun <T> import(
        open: () -> InputStream,
        expected: AssetHash? = null,
        use: suspend (AssetHash) -> T,
    ): T

    /**
     * Says that an existing page uses an asset, before one of its images does. Nothing has to say
     * when it no longer does: undo can bring the image back. Fails if the page or the file of the
     * asset is missing, for example when the asset comes from a notebook purged since.
     */
    suspend fun addToPage(pageId: UUID, hash: AssetHash)

    /** Returns the file of an asset, complete and never changed, or null if it is missing. */
    suspend fun find(hash: AssetHash): File?

    /**
     * Deletes the assets that no page uses, and what interrupted imports left. Only for the purge
     * of the trash. After a failure, it can be called again.
     */
    suspend fun deleteUnused()
}
