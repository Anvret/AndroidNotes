package com.anvret.androidnotes.data.strokes

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/**
 * The disk operations of the page files and of the assets, replaced in tests to simulate a full
 * disk or a crash. They block, and throw [IOException] when they fail. [write], [append] and
 * [replace] are on disk, not only in a cache, when they return.
 */
internal interface FileLayer {
    /** Returns the content of [file], or null if it does not exist. */
    fun read(file: File): ByteArray?

    /** Creates or overwrites [file]. A failure can leave it incomplete. */
    fun write(file: File, bytes: ByteArray)

    /** The same with all that [content] gives, without keeping it in memory. */
    fun write(file: File, content: InputStream)

    /**
     * Writes [bytes] at [offset] in [file], in place of all that follows, and creates the file if
     * needed. A failure can leave a part of [bytes], but never changes what is before [offset].
     */
    fun append(file: File, offset: Long, bytes: ByteArray)

    /** Renames [source] to [target], replacing it atomically. */
    fun replace(source: File, target: File)

    /** Deletes a file or an empty directory. Does nothing if [file] does not exist. */
    fun delete(file: File)

    /** Returns what [directory] contains, or nothing if it is not a directory but a link to one. */
    fun list(directory: File): List<File>
}

internal object DiskFileLayer : FileLayer {
    override fun read(file: File): ByteArray? =
        try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            null
        }

    override fun write(file: File, bytes: ByteArray) = append(file, 0, bytes)

    override fun write(file: File, content: InputStream) =
        append(file, 0) { channel -> content.copyTo(Channels.newOutputStream(channel)) }

    override fun append(file: File, offset: Long, bytes: ByteArray) =
        append(file, offset) { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
        }

    private inline fun append(file: File, offset: Long, write: (FileChannel) -> Unit) {
        createDirectory(file.absoluteFile.parentFile)
        FileChannel.open(file.toPath(), CREATE, WRITE).use { channel ->
            if (channel.size() < offset) throw IOException("$file is shorter than expected")
            channel.truncate(offset)
            channel.position(offset)
            write(channel)
            channel.force(true)
        }
        if (offset == 0L) syncDirectory(file.absoluteFile.parentFile)
    }

    override fun replace(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
        syncDirectory(target.absoluteFile.parentFile)
    }

    override fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    override fun list(directory: File): List<File> {
        if (!Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS)) return emptyList()
        return directory.listFiles()?.toList() ?: throw IOException("Cannot list $directory")
    }

    private fun createDirectory(directory: File?) {
        if (directory == null || directory.isDirectory) return
        createDirectory(directory.parentFile)
        if (!directory.mkdir() && !directory.isDirectory) {
            throw IOException("Cannot create $directory")
        }
        syncDirectory(directory.parentFile)
    }

    /** Without this, a new or renamed file can be missing after a power cut. */
    private fun syncDirectory(directory: File?) {
        if (directory == null) return
        val channel =
            try {
                FileChannel.open(directory.toPath(), READ)
            } catch (_: AccessDeniedException) {
                // Windows, where the unit tests can run, does not open directories. Any other
                // failure is thrown, or a compaction would delete the journal too early.
                return
            }
        channel.use { it.force(true) }
    }
}
