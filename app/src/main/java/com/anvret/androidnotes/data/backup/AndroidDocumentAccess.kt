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
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The calls themselves, with nothing else: what to make of the answers is in the caller. */
internal class AndroidDocumentAccess(private val resolver: ContentResolver) : DocumentAccess {
    override fun takePermission(uri: String, write: Boolean): Boolean =
        try {
            resolver.takePersistableUriPermission(uri.toUri(), flags(write))
            true
        } catch (_: SecurityException) {
            false
        }

    override fun releasePermission(uri: String, write: Boolean) {
        try {
            resolver.releasePersistableUriPermission(uri.toUri(), flags(write))
        } catch (_: SecurityException) {
            // The user took it back already.
        }
    }

    private fun flags(write: Boolean): Int =
        if (write) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        } else {
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        }

    override fun treeRoot(tree: String): String = orIoException {
        val uri = tree.toUri()
        DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            .toString()
    }

    override fun children(tree: String): List<Pair<String, DocumentAccess.Row>> {
        val uri = tree.toUri()
        val children = orIoException {
            DocumentsContract.buildChildDocumentsUriUsingTree(
                uri,
                DocumentsContract.getTreeDocumentId(uri),
            )
        }
        return query(children).map { row ->
            val document =
                if (row.id == null) "" else DocumentsContract.buildDocumentUriUsingTree(uri, row.id)
            document.toString() to row
        }
    }

    override fun query(uri: String): DocumentAccess.Row? = query(uri.toUri()).firstOrNull()

    private fun query(uri: Uri): List<DocumentAccess.Row> = orIoException {
        val rows = ArrayList<DocumentAccess.Row>()
        val cursor =
            resolver.query(uri, COLUMNS, null, null) ?: throw IOException("No answer for $uri")
        cursor.use {
            while (it.moveToNext()) {
                val flags = it.text(Document.COLUMN_FLAGS)?.toIntOrNull() ?: 0
                rows +=
                    DocumentAccess.Row(
                        it.text(Document.COLUMN_DOCUMENT_ID),
                        it.text(Document.COLUMN_DISPLAY_NAME),
                        it.text(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR,
                        it.text(Document.COLUMN_SIZE)?.toLongOrNull(),
                        canRename = flags and Document.FLAG_SUPPORTS_RENAME != 0,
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

    override fun create(folder: String, mimeType: String, name: String): String? = orIoException {
        DocumentsContract.createDocument(resolver, folder.toUri(), mimeType, name)?.toString()
    }

    override fun rename(uri: String, name: String): String? =
        try {
            DocumentsContract.renameDocument(resolver, uri.toUri(), name)?.toString()
        } catch (_: UnsupportedOperationException) {
            null
        } catch (e: RuntimeException) {
            throw IOException(e)
        }

    override fun delete(uri: String): Boolean = orIoException {
        DocumentsContract.deleteDocument(resolver, uri.toUri())
    }

    override fun openInput(uri: String): InputStream? = orIoException {
        resolver.openInputStream(uri.toUri())
    }

    override fun openOutput(uri: String): OutputStream? = orIoException {
        resolver.openFileDescriptor(uri.toUri(), "w")
    }
        ?.let(::SyncedOutput)

    override fun nameInUri(uri: String): String = uri.toUri().lastPathSegment.orEmpty()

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
