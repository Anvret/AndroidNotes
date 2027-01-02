package com.anvret.androidnotes.data.assets

import com.anvret.androidnotes.data.AssetDao
import com.anvret.androidnotes.data.AssetImporter
import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.strokes.DiskFileLayer
import com.anvret.androidnotes.data.strokes.FileLayer
import com.anvret.androidnotes.data.withIOExceptions
import com.anvret.androidnotes.model.AssetHash
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TEMPORARY_SUFFIX = ".tmp"

/**
 * Keeps the assets in [directory]. There must be one instance for the whole app: it knows which
 * imports are running.
 *
 * @param notebooksDirectory the folders of the notebooks, see [isDatabaseComplete]
 */
internal class FileAssetRepository(
    private val directory: File,
    private val notebooksDirectory: File,
    private val dao: AssetDao,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val files: FileLayer = DiskFileLayer,
) : AssetRepository {
    /**
     * Held to give a file its final name, to add a row, and from the check that an asset is not
     * used to its deletion. Never while a file is copied.
     */
    private val mutex = Mutex()

    /** The files that running imports are writing. Protected by [mutex]. */
    private val temporaryFiles = HashSet<File>()

    /** How many running imports hold each asset, which may have no row yet. As above. */
    private val holds = HashMap<AssetHash, Int>()

    override suspend fun <T> importAll(block: suspend AssetImporter.() -> T): T =
        withContext(dispatcher) {
            val importer = Importer()
            try {
                importer.block()
            } finally {
                withContext(NonCancellable) { importer.close() }
            }
        }

    private inner class Importer : AssetImporter {
        /** One entry per import. Null once closed. Protected by [mutex], like [holds]. */
        private var held: MutableList<AssetHash>? = ArrayList()

        override suspend fun import(open: () -> InputStream, expected: AssetHash?): AssetHash =
            withContext(dispatcher) {
                if (expected != null && holdExisting(expected)) return@withContext expected
                val temporary = File(directory, "${UUID.randomUUID()}$TEMPORARY_SUFFIX")
                mutex.withLock { temporaryFiles += temporary }
                try {
                    val hash = write(open, temporary)
                    if (expected != null && hash != expected) {
                        throw IOException("The asset is $hash instead of $expected")
                    }
                    mutex.withLock {
                        val held = checkNotNull(held) { "This import is over" }
                        // Over the same file if it is already there: that repairs a damaged one.
                        files.replace(temporary, file(hash))
                        hold(hash, held)
                    }
                    hash
                } finally {
                    withContext(NonCancellable) {
                        mutex.withLock {
                            // Already renamed if it succeeded.
                            deleteQuietly(temporary)
                            temporaryFiles -= temporary
                        }
                    }
                }
            }

        /** Returns whether the asset is there and good. If so, the purge leaves it alone. */
        private suspend fun holdExisting(hash: AssetHash): Boolean {
            // Held first: it could go away while it is read.
            mutex.withLock {
                val held = checkNotNull(held) { "This import is over" }
                if (!file(hash).isFile) return false
                hold(hash, held)
            }
            var isGood = false
            try {
                isGood = isGood(hash)
            } finally {
                if (!isGood) {
                    withContext(NonCancellable) {
                        mutex.withLock { if (held?.remove(hash) == true) release(hash) }
                    }
                }
            }
            return isGood
        }

        private fun hold(hash: AssetHash, held: MutableList<AssetHash>) {
            holds[hash] = (holds[hash] ?: 0) + 1
            held += hash
        }

        suspend fun close() = mutex.withLock {
            held?.forEach(::release)
            held = null
        }
    }

    override suspend fun addToPage(pageId: UUID, hash: AssetHash) =
        withContext(dispatcher) {
            mutex.withLock {
                // The purge may have deleted it since the caller got its hash.
                if (!file(hash).isFile) throw IOException("Asset $hash is missing")
                withIOExceptions { dao.insert(PageAssetEntity(pageId, hash.value)) }
            }
        }

    override suspend fun addAllToPage(pageId: UUID, hashes: Set<AssetHash>): Set<AssetHash> =
        if (hashes.isEmpty()) emptySet()
        else
            withContext(dispatcher) {
                // Held for both: a file found here is not one that the purge is about to delete.
                mutex.withLock {
                    withIOExceptions {
                        for (hash in hashes) dao.insert(PageAssetEntity(pageId, hash.value))
                    }
                    hashes.filterTo(LinkedHashSet()) { !file(it).isFile }
                }
            }

    override suspend fun find(hash: AssetHash): File? =
        withContext(dispatcher) { file(hash).takeIf { it.isFile } }

    override suspend fun deleteUnused() {
        withContext(NonCancellable + dispatcher) {
            var failure: IOException? = null
            val mayDeleteAssets = isDatabaseComplete()
            for (file in files.list(directory)) {
                try {
                    mutex.withLock { if (isUnused(file, mayDeleteAssets)) files.delete(file) }
                } catch (e: IOException) {
                    if (failure == null) failure = e else failure.addSuppressed(e)
                }
            }
            failure?.let { throw it }
        }
    }

    /** Any other file than ours is left alone. */
    private suspend fun isUnused(file: File, mayDeleteAssets: Boolean): Boolean {
        if (file.name.endsWith(TEMPORARY_SUFFIX)) return file !in temporaryFiles
        if (!mayDeleteAssets || !AssetHash.isValid(file.name)) return false
        return AssetHash(file.name) !in holds && !withIOExceptions { dao.isUsed(file.name) }
    }

    /**
     * Android replaces a damaged database by an empty one, where no asset looks used. Then there is
     * no notebook, or later the folders of the lost ones have no row: nothing is deleted. After the
     * purge of the only notebooks, their assets wait for a purge that finds another one.
     */
    private suspend fun isDatabaseComplete(): Boolean {
        // The folders first: the row of a notebook always comes before its folder.
        val folders = files.list(notebooksDirectory).map { it.name }
        val ids = withIOExceptions { dao.notebookIds() }.map { it.toString() }
        return ids.isNotEmpty() && ids.containsAll(folders)
    }

    private fun write(open: () -> InputStream, temporary: File): AssetHash {
        val digest = MessageDigest.getInstance("SHA-256")
        open().use { files.write(temporary, DigestInputStream(it, digest)) }
        return AssetHash(digest.digest().toHexString())
    }

    private suspend fun isGood(hash: AssetHash): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        try {
            file(hash).inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        } catch (_: IOException) {
            return false
        }
        return digest.digest().toHexString() == hash.value
    }

    private fun release(hash: AssetHash) {
        val left = holds.getValue(hash) - 1
        if (left == 0) holds -= hash else holds[hash] = left
    }

    /** The next [deleteUnused] deletes it if this fails. */
    private fun deleteQuietly(file: File) {
        try {
            files.delete(file)
        } catch (_: IOException) {}
    }

    private fun file(hash: AssetHash) = File(directory, hash.value)
}
