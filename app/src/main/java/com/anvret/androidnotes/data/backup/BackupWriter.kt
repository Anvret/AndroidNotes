package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.model.AssetHash
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val BUFFER_SIZE = 64 * 1024

/**
 * Writes the entries of a backup in their order: the pages, the assets, then [finish]. Blocks.
 *
 * @param checkActive called often. It throws to stop.
 */
internal class BackupWriter(
    output: OutputStream,
    private val header: Header,
    private val checkActive: () -> Unit,
) {
    private val output = DigestOutput(output)
    private val zip = ZipOutputStream(this.output.buffered(BUFFER_SIZE))
    private val entries = LinkedHashMap<String, SavedEntry>()

    init {
        writeUnlisted(HEADER_ENTRY, header.encode())
    }

    /**
     * @param file a page file, as [com.anvret.androidnotes.data.strokes.encodePageFile] gives it
     */
    fun writePage(pageId: UUID, file: ByteArray) =
        write(pageEntry(pageId), ByteArrayInputStream(file))

    fun writeDamagedPage(pageId: UUID, kind: PageFileKind, file: ByteArray) =
        write(damagedPageEntry(pageId, kind), ByteArrayInputStream(file))

    /**
     * @return whether the file is good. If it is not what its name says, it is written as a damaged
     *   one. If it cannot be read, or was deleted meanwhile, it is left out.
     */
    fun writeAsset(hash: AssetHash, file: File): Boolean = writeAsset(hash, file::inputStream)

    /** @param open gives the file from its start, twice */
    fun writeAsset(hash: AssetHash, open: () -> InputStream): Boolean {
        // Before its entry, whose name depends on it. An entry cannot be taken back.
        val sha256 =
            try {
                open().use { sha256Of(it) }
            } catch (_: IOException) {
                return false
            }
        val isGood = sha256 == hash.value
        val name = if (isGood) assetEntry(hash) else damagedAssetEntry(hash)
        // The purge can have deleted it meanwhile: nothing is written yet.
        val input =
            try {
                open()
            } catch (_: IOException) {
                return false
            }
        input.use { write(name, it) }
        return isGood
    }

    private fun sha256Of(content: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        copy(DigestInputStream(content, digest), OutputStream.nullOutputStream())
        return digest.digest().toHexString()
    }

    /** Ends the file and closes the output. Returns what [checkBackup] must find in it. */
    fun finish(notebooks: List<SavedNotebook>): CheckedBackup {
        val manifest = Manifest(header, notebooks, entries)
        writeUnlisted(MANIFEST_ENTRY, manifest.encode())
        zip.close()
        return CheckedBackup(manifest, output.sha256())
    }

    private fun writeUnlisted(name: String, content: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }

    private fun write(name: String, content: InputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        zip.putNextEntry(ZipEntry(name))
        val size = copy(DigestInputStream(content, digest), zip)
        zip.closeEntry()
        check(entries.put(name, SavedEntry(size, digest.digest().toHexString())) == null) {
            "$name is written twice"
        }
    }

    private fun copy(input: InputStream, output: OutputStream): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var size = 0L
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) return size
            output.write(buffer, 0, count)
            size += count
        }
    }
}

/** Digests what is really written. */
private class DigestOutput(output: OutputStream) : FilterOutputStream(output) {
    private val digest = MessageDigest.getInstance("SHA-256")

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        // Not one by one, as the parent class does.
        out.write(bytes, offset, length)
        digest.update(bytes, offset, length)
    }

    fun sha256(): String = digest.digest().toHexString()
}
