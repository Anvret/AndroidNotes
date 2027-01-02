package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val TREE = "tree:Backups"
private const val ROOT = "doc:Backups"

class DocumentBackupStorageTest {
    private val access = FakeDocumentAccess()
    private val storage = DocumentBackupStorage(access)

    @Test
    fun `a folder that is gone, refused or not a folder is missing`() {
        access.permissionRefused = true
        assertMissing { storage.keepFolder(TREE) }
        assertMissing { storage.folder(TREE) }
        access.documents[ROOT] = row("Backups", isFolder = false)
        assertMissing { storage.folder(TREE) }
        access.documents[ROOT] = row("Backups", isFolder = true)
        access.failure = IOException("The other app died")
        assertMissing { storage.folder(TREE) }

        access.failure = null
        assertEquals("Backups", storage.folder(TREE).name)
    }

    @Test
    fun `a file whose access cannot be kept is still used`() {
        access.permissionRefused = true

        storage.keepFile("doc:a.zip")

        access.documents["doc:a.zip"] = row("a.zip")
        assertEquals("a.zip", storage.file("doc:a.zip").name)
    }

    @Test
    fun `a file without a name is named by its URI`() {
        assertEquals("doc:gone.zip", storage.file("doc:gone.zip").name)
        access.failure = IOException("The other app died")
        assertEquals("doc:gone.zip", storage.file("doc:gone.zip").name)
    }

    @Test
    fun `only the files of the folder are listed`() {
        val folder = folder()
        access.documents["doc:a.zip"] = row("a.zip")
        access.documents["doc:sub"] = row("sub", isFolder = true)
        access.documents["doc:odd"] = DocumentAccess.Row(null, "odd", false, 1, false)

        assertEquals(listOf("a.zip"), folder.list().map { it.name })
        assertEquals(listOf("doc:a.zip"), folder.list().map { it.uri })
    }

    @Test
    fun `a backup is created as a ZIP, a temporary file as anything, with the name given`() {
        val folder = folder()
        access.changeName = { "$it (1)" }

        val zip = folder.create("a.zip")
        val temporary = folder.create("a.zip.tmp")

        assertEquals("a.zip (1)", zip.name)
        assertEquals(
            listOf("application/zip", "application/octet-stream"),
            access.created.map { it.second },
        )
        assertEquals("a.zip.tmp (1)", temporary.name)
        access.refusesCreate = true
        assertFails { folder.create("b.zip") }
    }

    @Test
    fun `a file is written, read, renamed if the other app can, and deleted`() {
        val document = folder().create("a.zip.tmp")
        document.openOutput().use { it.write(byteArrayOf(1, 2, 3)) }
        assertEquals(3L, document.size())
        assertEquals(listOf<Byte>(1, 2, 3), document.openInput().readBytes().toList())

        access.canRename = false
        assertNull(document.rename("a.zip"))
        access.canRename = true
        access.renameUnsupported = true
        assertNull(document.rename("a.zip"))
        access.renameUnsupported = false
        val renamed = document.rename("a.zip")!!
        assertEquals("a.zip", renamed.name)

        access.refusesDelete = true
        assertFails { renamed.delete() }
        access.refusesDelete = false
        renamed.delete()
        assertTrue(access.documents.keys == setOf(ROOT))
        assertFails { renamed.openInput() }
        assertFails { renamed.openOutput() }
        assertNull(renamed.size())
    }

    private fun folder(): BackupFolder {
        access.documents[ROOT] = row("Backups", isFolder = true)
        return storage.folder(TREE)
    }

    private fun row(name: String, isFolder: Boolean = false) =
        DocumentAccess.Row(name, name, isFolder, null, canRename = false)

    private fun assertMissing(call: () -> Unit) {
        try {
            call()
            fail()
        } catch (e: BackupException) {
            assertEquals(BackupError.FOLDER_MISSING, e.error)
        }
    }

    private fun assertFails(call: () -> Unit) {
        try {
            call()
            fail()
        } catch (_: IOException) {}
    }
}

/** One folder, [ROOT], that holds every other document. */
private class FakeDocumentAccess : DocumentAccess {
    val documents = LinkedHashMap<String, DocumentAccess.Row>()
    private val contents = HashMap<String, ByteArray>()
    val created = ArrayList<Pair<String, String>>()
    var permissionRefused = false
    var failure: IOException? = null
    var changeName: (String) -> String = { it }
    var refusesCreate = false
    var canRename = true
    var renameUnsupported = false
    var refusesDelete = false

    override fun takePermission(uri: String, write: Boolean) = !permissionRefused

    override fun releasePermission(uri: String, write: Boolean) {}

    override fun treeRoot(tree: String): String {
        failure?.let { throw it }
        return ROOT
    }

    override fun children(tree: String) = documents.filterKeys { it != ROOT }.toList()

    override fun query(uri: String): DocumentAccess.Row? {
        failure?.let { throw it }
        val row = documents[uri] ?: return null
        val size = contents[uri]?.size?.toLong() ?: row.size
        return DocumentAccess.Row(row.id, row.name, row.isFolder, size, canRename)
    }

    override fun create(folder: String, mimeType: String, name: String): String? {
        if (refusesCreate) return null
        val given = changeName(name)
        created += given to mimeType
        documents["doc:$given"] = DocumentAccess.Row(given, given, false, 0, canRename)
        return "doc:$given"
    }

    override fun rename(uri: String, name: String): String? {
        if (renameUnsupported) return null
        val row = documents.remove(uri) ?: throw IOException("gone")
        documents["doc:$name"] = DocumentAccess.Row(name, name, row.isFolder, row.size, canRename)
        contents.remove(uri)?.let { contents["doc:$name"] = it }
        return "doc:$name"
    }

    override fun delete(uri: String): Boolean {
        if (refusesDelete) return false
        contents -= uri
        return documents.remove(uri) != null
    }

    override fun openInput(uri: String): InputStream? = contents[uri]?.inputStream()

    override fun openOutput(uri: String): OutputStream? {
        if (uri !in documents) return null
        return object : ByteArrayOutputStream() {
            override fun close() {
                contents[uri] = toByteArray()
            }
        }
    }

    override fun nameInUri(uri: String) = uri
}
