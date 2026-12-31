package com.anvret.androidnotes.data.backup

import android.content.ContentResolver
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.net.toUri
import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val READ_WRITE =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

private const val ZIP_MIME_TYPE = "application/zip"

/** For any extension: the app that keeps the folder then has no reason to add one. */
private const val ANY_MIME_TYPE = "application/octet-stream"

/** What the pickers of Android give, on the disk of the device or in another app. */
internal class DocumentBackupStorage(private val resolver: ContentResolver) : BackupStorage {
    override fun keepFolder(uri: String) =
        try {
            resolver.takePersistableUriPermission(uri.toUri(), READ_WRITE)
        } catch (e: SecurityException) {
            throw BackupException(BackupError.FOLDER_MISSING, e)
        }

    override fun releaseFolder(uri: String) = release(uri, READ_WRITE)

    override fun keepFile(uri: String) {
        try {
            resolver.takePersistableUriPermission(
                uri.toUri(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Not all apps allow it. The access lasts as long as the screen that got it.
        }
    }

    override fun releaseFile(uri: String) = release(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun release(uri: String, flags: Int) {
        try {
            resolver.releasePersistableUriPermission(uri.toUri(), flags)
        } catch (_: SecurityException) {
            // The user took it back already.
        }
    }

    override fun folder(uri: String): BackupFolder {
        val tree = uri.toUri()
        try {
            val root = orIoException {
                val id = DocumentsContract.getTreeDocumentId(tree)
                DocumentsContract.buildDocumentUriUsingTree(tree, id)
            }
            val row = queryRow(root) ?: throw IOException("$uri is gone")
            if (!row.isFolder) throw IOException("$uri is not a folder")
            return DocumentFolder(tree, root, row.name.orEmpty())
        } catch (e: IOException) {
            throw BackupException(BackupError.FOLDER_MISSING, e)
        }
    }

    override fun file(uri: String): BackupDocument {
        val name =
            try {
                queryRow(uri.toUri())?.name
            } catch (_: IOException) {
                // Only for the user. Opening it will tell.
                null
            }
        return DocumentFile(uri.toUri(), name ?: uri.toUri().lastPathSegment.orEmpty())
    }

    private class Row(
        val id: String?,
        val name: String?,
        val isFolder: Boolean,
        val size: Long?,
        val flags: Int,
    )

    private fun queryRow(uri: Uri): Row? = query(uri).firstOrNull()

    private fun query(uri: Uri): List<Row> = orIoException {
        val rows = ArrayList<Row>()
        val cursor =
            resolver.query(uri, COLUMNS, null, null) ?: throw IOException("No answer for $uri")
        cursor.use {
            while (it.moveToNext()) {
                rows +=
                    Row(
                        it.text(Document.COLUMN_DOCUMENT_ID),
                        it.text(Document.COLUMN_DISPLAY_NAME),
                        it.text(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR,
                        it.text(Document.COLUMN_SIZE)?.toLongOrNull(),
                        it.text(Document.COLUMN_FLAGS)?.toIntOrNull() ?: 0,
                    )
            }
        }
        rows
    }

    /** Some apps leave a column out. */
    private fun Cursor.text(column: String): String? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getString(index)
    }

    private inner class DocumentFolder(
        private val tree: Uri,
        private val root: Uri,
        override val name: String,
    ) : BackupFolder {
        override fun list(): List<BackupDocument> {
            val children =
                DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
            return query(children)
                .filter { !it.isFolder && it.id != null }
                .map { row ->
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, row.id)
                    DocumentFile(uri, row.name.orEmpty())
                }
        }

        override fun create(name: String): BackupDocument {
            val type = if (name.endsWith(".zip")) ZIP_MIME_TYPE else ANY_MIME_TYPE
            val uri =
                orIoException { DocumentsContract.createDocument(resolver, root, type, name) }
                    ?: throw IOException("The folder refused a new file")
            return DocumentFile(uri, nameOf(uri) ?: name)
        }
    }

    private fun nameOf(uri: Uri): String? =
        try {
            queryRow(uri)?.name
        } catch (_: IOException) {
            null
        }

    private inner class DocumentFile(private val document: Uri, override val name: String) :
        BackupDocument {
        override val uri = document.toString()

        override fun size(): Long? =
            try {
                queryRow(document)?.size
            } catch (_: IOException) {
                null
            }

        override fun openInput(): InputStream =
            orIoException { resolver.openInputStream(document) }
                ?: throw IOException("Cannot read $name")

        override fun openOutput(): OutputStream =
            SyncedOutput(
                orIoException { resolver.openFileDescriptor(document, "w") }
                    ?: throw IOException("Cannot write $name"),
            )

        override fun rename(name: String): BackupDocument? {
            val flags = queryRow(document)?.flags ?: 0
            if (flags and Document.FLAG_SUPPORTS_RENAME == 0) return null
            val renamed =
                try {
                    DocumentsContract.renameDocument(resolver, document, name)
                } catch (_: UnsupportedOperationException) {
                    null
                } catch (e: RuntimeException) {
                    throw IOException(e)
                } ?: return null
            return DocumentFile(renamed, nameOf(renamed) ?: name)
        }

        override fun delete() {
            if (!orIoException { DocumentsContract.deleteDocument(resolver, document) }) {
                throw IOException("Cannot delete $name")
            }
        }
    }

    /** The other app can answer with any of these, for example when its folder is gone. */
    private inline fun <T> orIoException(call: () -> T): T =
        try {
            call()
        } catch (e: RuntimeException) {
            throw IOException(e)
        }

    private companion object {
        val COLUMNS =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_FLAGS,
            )
    }
}

/** Its content is on the disk once it is closed, unless it is not a file but a pipe. */
private class SyncedOutput(private val descriptor: ParcelFileDescriptor) : OutputStream() {
    private val output = FileOutputStream(descriptor.fileDescriptor)
    private var isClosed = false

    override fun write(byte: Int) = output.write(byte)

    override fun write(bytes: ByteArray, offset: Int, length: Int) =
        output.write(bytes, offset, length)

    override fun close() {
        if (isClosed) return
        isClosed = true
        descriptor.use {
            try {
                Os.fsync(descriptor.fileDescriptor)
            } catch (e: ErrnoException) {
                val isPipe = e.errno == OsConstants.EINVAL || e.errno == OsConstants.ENOTSUP
                if (!isPipe) throw IOException(e)
            }
        }
    }
}
