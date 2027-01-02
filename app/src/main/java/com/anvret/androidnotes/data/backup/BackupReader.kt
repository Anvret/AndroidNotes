package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.strokes.PageReadOnlyException
import com.anvret.androidnotes.data.strokes.decodePageFile
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

private const val BUFFER_SIZE = 64 * 1024

/** For what is decoded in memory. The largest real page is far below: hours of writing. */
private const val MAX_DECODED_SIZE = 64 * 1024 * 1024

/** For the names kept in memory while a file is checked. */
private const val MAX_ENTRY_COUNT = 1_000_000

/** A backup whose every entry is there, complete and readable. */
internal class CheckedBackup(
    val manifest: Manifest,
    /** Of the whole file, in lower case hexadecimal digits. */
    val sha256: String,
)

/**
 * Reads a whole backup without changing anything, from its first byte to its last one: every entry
 * must be in the manifest and have its size and its SHA-256, every page file must be readable, and
 * every asset must be what its name says. Blocks.
 *
 * The file is not trusted: names are never used as paths, and what is unpacked is never kept in
 * memory above a limit.
 *
 * @param open gives the file from its start
 * @param onRead receives the number of bytes read so far. It can throw to stop.
 * @throws BackupException if the backup is refused, or if the file cannot be read
 */
internal fun checkBackup(open: () -> InputStream, onRead: (Long) -> Unit = {}): CheckedBackup {
    val source = SourceStream(openSource(open), onRead)
    return source.use {
        source.orDamaged {
            val manifest = ZipInputStream(source.buffered(BUFFER_SIZE)).checkEntries()
            // What follows the entries repeats them, for the other programs.
            source.readToEnd()
            CheckedBackup(manifest, source.sha256())
        }
    }
}

private fun ZipInputStream.checkEntries(): Manifest {
    if (nextEntry?.name != HEADER_ENTRY) throw BackupException(BackupError.NOT_A_BACKUP)
    val header = decodeHeader(readEntry())
    val found = HashMap<String, SavedEntry>()
    while (true) {
        val name = requireNotNull(nextEntry) { "No manifest: the file is cut" }.name
        if (name == MANIFEST_ENTRY) break
        require(isEntryName(name)) { "Not a name of ours: $name" }
        require(name !in found) { "$name is there twice" }
        require(found.size < MAX_ENTRY_COUNT) { "Too many entries" }
        found[name] = checkEntry(name)
    }
    val manifest = decodeManifest(readEntry())
    require(nextEntry == null) { "Something after the manifest" }
    require(manifest.header == header) { "Two different headers" }
    require(manifest.entries == found) { "The entries are not those of the manifest" }
    return manifest
}

private fun ZipInputStream.checkEntry(name: String): SavedEntry {
    val pageId = pageOfEntry(name)
    if (pageId != null) {
        val bytes = readEntry()
        try {
            decodePageFile(bytes, pageId)
        } catch (e: PageReadOnlyException) {
            val isNewer = e.reason == ReadOnlyReason.NEWER_VERSION
            throw BackupException(if (isNewer) BackupError.NEWER else BackupError.DAMAGED, e)
        }
        return SavedEntry(bytes.size.toLong(), sha256Of(bytes))
    }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_SIZE)
    var size = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
        size += count
    }
    val sha256 = digest.digest().toHexString()
    val asset = assetOfEntry(name)
    require(asset == null || asset.value == sha256) { "$name is not what its name says" }
    return SavedEntry(size, sha256)
}

/**
 * Whatever size the entry says it has. Read in pieces, then copied once: the memory it takes is
 * never more than twice [limit].
 *
 * @param limit refused above, at most [MAX_DECODED_SIZE]
 */
private fun ZipInputStream.readEntry(limit: Long = MAX_DECODED_SIZE.toLong()): ByteArray {
    val max = minOf(limit, MAX_DECODED_SIZE.toLong())
    val pieces = ArrayList<ByteArray>()
    var size = 0L
    while (true) {
        val piece = ByteArray(BUFFER_SIZE)
        var filled = 0
        while (filled < piece.size) {
            val count = read(piece, filled, piece.size - filled)
            if (count < 0) break
            filled += count
        }
        require(size + filled <= max) { "Too large" }
        size += filled
        if (filled < piece.size) {
            pieces += piece.copyOf(filled)
            break
        }
        pieces += piece
    }
    val bytes = ByteArray(size.toInt())
    var offset = 0
    for (piece in pieces) {
        piece.copyInto(bytes, offset)
        offset += piece.size
    }
    return bytes
}

/**
 * Tells whether a file is a backup, from its first bytes only.
 *
 * @throws BackupException as [checkBackup]
 */
internal fun readHeader(open: () -> InputStream): Header {
    val source = SourceStream(openSource(open)) {}
    return source.use {
        source.orDamaged {
            val zip = ZipInputStream(source)
            if (zip.nextEntry?.name != HEADER_ENTRY) {
                throw BackupException(BackupError.NOT_A_BACKUP)
            }
            decodeHeader(zip.readEntry())
        }
    }
}

/**
 * Gives the entries of a backup that was checked. The file can have changed or gone since: each
 * entry is checked again. Entries read in their order in the file take one reading of it.
 *
 * @param onRead as for [checkBackup]
 */
internal class BackupEntries(
    private val open: () -> InputStream,
    private val manifest: Manifest,
    private val onRead: () -> Unit,
) : Closeable {
    private var source: SourceStream? = null
    private var zip: ZipInputStream? = null

    /**
     * Reads a page file or a damaged file.
     *
     * @throws BackupException if the file cannot be read any more, or is not the same
     */
    fun read(name: String): ByteArray =
        find(name) { zip, entry ->
            // Never more than the checked size, whatever the file has become.
            val bytes = zip.readEntry(limit = entry.size)
            require(bytes.size.toLong() == entry.size && sha256Of(bytes) == entry.sha256) {
                "$name changed"
            }
            bytes
        }

    /**
     * Gives an entry as a stream, to be read before any other call. Its reader checks what it gets.
     * A failure of the file itself is a [BackupException].
     */
    fun open(name: String): InputStream = find(name) { zip, _ -> EntryStream(zip) }

    private inner class EntryStream(zip: ZipInputStream) : FilterInputStream(zip) {
        override fun read(): Int = source().orDamaged { super.read() }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
            source().orDamaged { super.read(bytes, offset, length) }

        /** The other entries are still to be read. */
        override fun close() = Unit
    }

    private fun <T> find(name: String, use: (ZipInputStream, SavedEntry) -> T): T {
        val entry = manifest.entries[name] ?: throw BackupException(BackupError.DAMAGED)
        // From where the last entry ends, then once more from the start.
        repeat(2) {
            val zip = zip ?: start()
            val found =
                source().orDamaged {
                    generateSequence { zip.nextEntry }.any { it.name == name }
                }
            if (found) return source().orDamaged { use(zip, entry) }
            close()
        }
        throw BackupException(BackupError.DAMAGED)
    }

    private fun start(): ZipInputStream {
        val source = SourceStream(openSource(open)) { onRead() }
        this.source = source
        return ZipInputStream(source.buffered(BUFFER_SIZE)).also { zip = it }
    }

    private fun source() = checkNotNull(source)

    override fun close() {
        source?.close()
        source = null
        zip = null
    }
}

private fun openSource(open: () -> InputStream): InputStream =
    try {
        open()
    } catch (e: IOException) {
        throw e as? BackupException ?: BackupException(BackupError.FILE_UNREADABLE, e)
    }

/** Counts and digests what is read, and remembers whether the file itself failed. */
private class SourceStream(input: InputStream, private val onRead: (Long) -> Unit) :
    FilterInputStream(input) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var count = 0L
    private var failure: IOException? = null

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xFF
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        val read =
            try {
                `in`.read(bytes, offset, length)
            } catch (e: IOException) {
                failure = e
                throw e
            }
        if (read > 0) {
            digest.update(bytes, offset, read)
            count += read
        }
        onRead(count)
        return read
    }

    override fun skip(count: Long): Long {
        val buffer = ByteArray(minOf(count, BUFFER_SIZE.toLong()).toInt())
        return read(buffer, 0, buffer.size).coerceAtLeast(0).toLong()
    }

    override fun markSupported() = false

    override fun close() {
        try {
            super.close()
        } catch (_: IOException) {
            // All that was needed is read.
        }
    }

    fun readToEnd() {
        val buffer = ByteArray(BUFFER_SIZE)
        while (read(buffer, 0, buffer.size) >= 0) Unit
    }

    fun sha256(): String = digest.digest().toHexString()

    /** Tells a file that cannot be read from one whose content is wrong. */
    inline fun <T> orDamaged(read: () -> T): T =
        try {
            com.anvret.androidnotes.data.backup.orDamaged(read)
        } catch (e: BackupException) {
            throw failure?.let { BackupException(BackupError.FILE_UNREADABLE, it) } ?: e
        }
}

internal fun sha256Of(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
