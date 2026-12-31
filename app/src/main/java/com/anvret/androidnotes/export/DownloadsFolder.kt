package com.anvret.androidnotes.export

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The public Downloads folder. An app needs no permission for the files it creates there. Android
 * numbers the names already taken, and deletes by itself, after some days, a file left pending
 * because the app was killed.
 */
class DownloadsFolder(private val resolver: ContentResolver) : ExportFolder {
    override fun create(name: String): PendingFile {
        val uri =
            try {
                insert(name)
            } catch (_: IllegalStateException) {
                // Android gives up after about thirty files of the same name.
                storage { insert(dated(name)) }
            }
        return DownloadedFile(uri ?: throw IOException("Downloads refused a new file"))
    }

    private fun insert(name: String): Uri? {
        val values =
            ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, name)
                put(MediaColumns.MIME_TYPE, PDF_MIME_TYPE)
                put(MediaColumns.IS_PENDING, 1)
            }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }

    private fun dated(name: String): String {
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))
        return "${name.substringBeforeLast('.')} $time.pdf"
    }

    private inner class DownloadedFile(private val uri: Uri) : PendingFile {
        override fun openOutput(): OutputStream =
            storage { resolver.openOutputStream(uri) } ?: throw IOException("Cannot open $uri")

        override fun publish(): String {
            val values = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
            if (storage { resolver.update(uri, values, null, null) } == 0) {
                throw IOException("$uri is gone")
            }
            return uri.toString()
        }

        override fun delete() {
            storage { resolver.delete(uri, null, null) }
        }
    }

    /** MediaStore reports some storage failures, such as no free name, as other exceptions. */
    private inline fun <T> storage(action: () -> T): T =
        try {
            action()
        } catch (e: IllegalStateException) {
            throw IOException(e)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        }
}
