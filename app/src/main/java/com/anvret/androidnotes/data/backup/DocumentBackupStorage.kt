package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val ZIP_MIME_TYPE = "application/zip"

/** For any extension: the app that keeps the folder then has no reason to add one. */
private const val ANY_MIME_TYPE = "application/octet-stream"

/**
 * The calls to the apps that keep the files that the pickers of Android give: see
 * [AndroidDocumentAccess]. Documents are named by the text of their content URI. Everything blocks,
 * and whatever the other app answers, a failure is an [IOException].
 */
internal interface DocumentAccess {
    class Row(
        /** Null if the other app leaves it out, like the other columns. */
        val id: String?,
        val name: String?,
        val isFolder: Boolean,
        val size: Long?,
        val canRename: Boolean,
    )

    /**
     * Keeps the access to [uri] after a restart.
     *
     * @return false if Android refuses
     */
    fun takePermission(uri: String, write: Boolean): Boolean

    /** Does nothing if the user took it back already. */
    fun releasePermission(uri: String, write: Boolean)

    /** The document of the folder that the tree [tree] gives. */
    fun treeRoot(tree: String): String

    /** The documents in the folder of [tree], by URI. */
    fun children(tree: String): List<Pair<String, Row>>

    /** Null if there is no such document. */
    fun query(uri: String): Row?

    /** @return its URI, or null if the other app refuses */
    fun create(folder: String, mimeType: String, name: String): String?

    /** @return its new URI, or null if the other app cannot rename it: then nothing changed */
    fun rename(uri: String, name: String): String?

    /** @return false if the other app refuses */
    fun delete(uri: String): Boolean

    fun openInput(uri: String): InputStream?

    /** Everything is written, and as far as Android allows it on the disk, once it is closed. */
    fun openOutput(uri: String): OutputStream?

    /** What the URI itself says of the name of the document. */
    fun nameInUri(uri: String): String
}

/** What the pickers of Android give, on the disk of the device or in another app. */
internal class DocumentBackupStorage(private val access: DocumentAccess) : BackupStorage {
    override fun keepFolder(uri: String) {
        if (!access.takePermission(uri, write = true)) {
            throw BackupException(BackupError.FOLDER_MISSING)
        }
    }

    override fun releaseFolder(uri: String) = access.releasePermission(uri, write = true)

    override fun keepFile(uri: String) {
        // Not all apps allow it. The access then lasts as long as the screen that got it.
        access.takePermission(uri, write = false)
    }

    override fun releaseFile(uri: String) = access.releasePermission(uri, write = false)

    override fun folder(uri: String): BackupFolder =
        try {
            val root = access.treeRoot(uri)
            val row = access.query(root) ?: throw IOException("$uri is gone")
            if (!row.isFolder) throw IOException("$uri is not a folder")
            DocumentFolder(uri, root, row.name.orEmpty())
        } catch (e: IOException) {
            throw BackupException(BackupError.FOLDER_MISSING, e)
        }

    override fun file(uri: String): BackupDocument {
        val name =
            try {
                access.query(uri)?.name
            } catch (_: IOException) {
                // Only for the user. Opening it will tell.
                null
            }
        return DocumentFile(uri, name ?: access.nameInUri(uri))
    }

    private inner class DocumentFolder(
        private val tree: String,
        private val root: String,
        override val name: String,
    ) : BackupFolder {
        override fun list(): List<BackupDocument> =
            access
                .children(tree)
                .filter { (_, row) -> !row.isFolder && row.id != null }
                .map { (uri, row) -> DocumentFile(uri, row.name.orEmpty()) }

        override fun create(name: String): BackupDocument {
            val type = if (name.endsWith(".zip")) ZIP_MIME_TYPE else ANY_MIME_TYPE
            val uri =
                access.create(root, type, name)
                    ?: throw IOException("The folder refused a new file")
            return DocumentFile(uri, nameOf(uri) ?: name)
        }
    }

    private fun nameOf(uri: String): String? =
        try {
            access.query(uri)?.name
        } catch (_: IOException) {
            null
        }

    private inner class DocumentFile(override val uri: String, override val name: String) :
        BackupDocument {
        override fun size(): Long? =
            try {
                access.query(uri)?.size
            } catch (_: IOException) {
                null
            }

        override fun openInput(): InputStream =
            access.openInput(uri) ?: throw IOException("Cannot read $name")

        override fun openOutput(): OutputStream =
            access.openOutput(uri) ?: throw IOException("Cannot write $name")

        override fun rename(name: String): BackupDocument? {
            if (access.query(uri)?.canRename != true) return null
            val renamed = access.rename(uri, name) ?: return null
            return DocumentFile(renamed, nameOf(renamed) ?: name)
        }

        override fun delete() {
            if (!access.delete(uri)) throw IOException("Cannot delete $name")
        }
    }
}
