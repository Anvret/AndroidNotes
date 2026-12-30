package com.anvret.androidnotes.export

import android.net.Uri
import android.provider.MediaStore.MediaColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsFolderTest {
    private val resolver =
        InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
    private val folder = DownloadsFolder(resolver)
    private val title = "test-${UUID.randomUUID()}"
    private val saved = mutableListOf<Uri>()

    @After
    fun deleteFiles() {
        saved.forEach { resolver.delete(it, null, null) }
    }

    @Test
    fun aFileIsSavedInDownloadsAndIsNoLongerPending() {
        val uri = save("content")

        assertEquals("content", read(uri))
        assertEquals("$title.pdf", column(uri, MediaColumns.DISPLAY_NAME))
        assertEquals("Download/", column(uri, MediaColumns.RELATIVE_PATH))
        assertEquals("0", column(uri, MediaColumns.IS_PENDING))
    }

    /** Many: Android alone stops numbering after about thirty files. */
    @Test
    fun filesOfTheSameNameAreAllKept() {
        val uris = List(40) { save("content $it") }

        assertEquals(List(40) { "content $it" }, uris.map { read(it) })
        assertEquals(40, uris.map { column(it, MediaColumns.DISPLAY_NAME) }.toSet().size)
    }

    @Test
    fun aDeletedFileLeavesNothing() {
        val file = folder.create("$title.pdf")
        file.openOutput().use { it.write(1) }
        file.delete()

        // The name is free again.
        assertEquals("$title.pdf", column(save("content"), MediaColumns.DISPLAY_NAME))
    }

    private fun save(content: String): Uri {
        val file = folder.create("$title.pdf")
        file.openOutput().use { it.write(content.toByteArray()) }
        return Uri.parse(file.publish()).also { saved += it }
    }

    private fun read(uri: Uri): String =
        resolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }

    private fun column(uri: Uri, name: String): String? =
        resolver.query(uri, arrayOf(name), null, null, null)!!.use {
            it.moveToFirst()
            it.getString(0)
        }
}
