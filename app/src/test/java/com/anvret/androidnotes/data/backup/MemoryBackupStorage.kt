package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Folders in memory, as different apps can keep them. */
internal class MemoryBackupStorage : BackupStorage {
    val folders = mutableMapOf<String, MemoryFolder>()
    val keptFolders = mutableSetOf<String>()
    val keptFiles = mutableSetOf<String>()

    override fun keepFolder(uri: String) {
        keptFolders += uri
    }

    override fun releaseFolder(uri: String) {
        keptFolders -= uri
    }

    override fun folder(uri: String): BackupFolder =
        folders[uri]?.takeIf { uri in keptFolders && !it.isGone }
            ?: throw BackupException(BackupError.FOLDER_MISSING)

    override fun keepFile(uri: String) {
        keptFiles += uri
    }

    override fun releaseFile(uri: String) {
        keptFiles -= uri
    }

    override fun file(uri: String): BackupDocument =
        folders.values.firstNotNullOfOrNull { folder ->
            folder.list().find { it.uri == uri }
        } ?: throw BackupException(BackupError.FILE_UNREADABLE)
}

internal class MemoryFolder(override val name: String = "Sauvegardes") : BackupFolder {
    /** In the order they were created. */
    val files = LinkedHashMap<String, ByteArray>()

    /** Called before every change, and before every 1,000 bytes written. It can fail. */
    var onChange: () -> Unit = {}

    var canRename = true
    var isGone = false

    /** What the app that keeps the folder makes of a new name. */
    var changeName: (String) -> String = { it }

    /** What it really keeps of a file. */
    var changeContent: (ByteArray) -> ByteArray = { it }

    override fun list(): List<BackupDocument> {
        if (isGone) throw BackupException(BackupError.FOLDER_MISSING)
        return files.keys.map { Document(it) }
    }

    override fun create(name: String): BackupDocument {
        onChange()
        if (isGone) throw BackupException(BackupError.FOLDER_MISSING)
        val given = freeName(changeName(name))
        files[given] = ByteArray(0)
        return Document(given)
    }

    private fun freeName(name: String): String =
        generateSequence(name) { "$it (1)" }.first { it !in files }

    fun document(name: String): BackupDocument = Document(name)

    private inner class Document(override val name: String) : BackupDocument {
        override val uri = "memory:${this@MemoryFolder.name}/$name"

        private fun content(): ByteArray =
            files[name]?.takeIf { !isGone } ?: throw FileNotFoundException(name)

        override fun size() = content().size.toLong()

        override fun openInput(): InputStream = content().inputStream()

        override fun openOutput(): OutputStream {
            onChange()
            content()
            return object : OutputStream() {
                private val written = ByteArrayOutputStream()

                override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    for (start in 0 until length step 1_000) {
                        if (isGone) throw IOException("The folder is gone")
                        onChange()
                        written.write(bytes, offset + start, minOf(1_000, length - start))
                        files[name] = written.toByteArray()
                    }
                }

                override fun close() {
                    files[name]?.let { files[name] = changeContent(written.toByteArray()) }
                }
            }
        }

        override fun rename(name: String): BackupDocument? {
            if (!canRename) return null
            onChange()
            val content = content()
            val given = freeName(changeName(name))
            files.remove(this.name)
            files[given] = content
            return Document(given)
        }

        override fun delete() {
            onChange()
            files.remove(name)
        }
    }
}
