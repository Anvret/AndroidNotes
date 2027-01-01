package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.proto.BackupHeader
import com.anvret.androidnotes.data.proto.BackupManifest
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.encodePageFile
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.data.strokes.withFooter
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okio.ByteString.Companion.decodeHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupReaderTest {
    private val page = encodePageFile(PAGE.id, PageContent(listOf(stroke(0), stroke(1))))
    private val picture = "a picture".toByteArray()
    private val asset = "assets/${sha256Of(picture)}"
    private val notebooks = listOf(SavedNotebook(NOTEBOOK, listOf(SavedPage(PAGE))))

    @Test
    fun `everything that is written is read back`() {
        val source = PageSource(assetOfEntry(asset)!!, PageSourceKind.PDF, 3)
        val imported = PAGE.copy(id = UUID(1, 1), deletedAt = 0, source = source)
        val notebooks =
            listOf(
                SavedNotebook(
                    NOTEBOOK,
                    listOf(SavedPage(PAGE), SavedPage(imported, true, setOf(source.hash))),
                ),
                SavedNotebook(NOTEBOOK.copy(id = UUID(1, 2), title = "", deletedAt = 4), listOf()),
            )
        val backup = backup(notebooks = notebooks)

        val manifest = check(backup).manifest

        assertEquals(HEADER, manifest.header)
        assertEquals(notebooks, manifest.notebooks)
        assertEquals(setOf(pageEntry(PAGE.id), asset), manifest.entries.keys)
        assertEquals(HEADER, readHeader { backup.inputStream() })
        BackupEntries({ backup.inputStream() }, manifest) {}
            .use { entries ->
                // In any order.
                assertArrayEquals(picture, entries.open(asset).use { it.readBytes() })
                assertArrayEquals(page, entries.read(pageEntry(PAGE.id)))
                assertArrayEquals(page, entries.read(pageEntry(PAGE.id)))
            }
    }

    @Test
    fun `an asset deleted between its hash and its copy is left out`() {
        val output = ByteArrayOutputStream()
        val writer = BackupWriter(output, HEADER) {}
        var opened = 0

        val isWritten =
            writer.writeAsset(assetOfEntry(asset)!!) {
                if (opened++ == 0) picture.inputStream() else throw FileNotFoundException(asset)
            }
        val expected = writer.finish(notebooks)

        assertFalse(isWritten)
        assertEquals(emptyMap<String, SavedEntry>(), expected.manifest.entries)
        assertEquals(expected.manifest, check(output.toByteArray()).manifest)
    }

    @Test
    fun `a damaged byte anywhere is refused, or changes nothing that is restored`() {
        val backup = backup()
        val expected = check(backup).manifest
        var refused = 0
        for (index in backup.indices) {
            for (change in listOf(1, 0x80, 0xFF)) {
                val damaged = backup.copyOf()
                damaged[index] = (damaged[index].toInt() xor change).toByte()
                try {
                    assertEquals("byte $index", expected, check(damaged).manifest)
                } catch (e: BackupException) {
                    val expectedErrors =
                        setOf(BackupError.DAMAGED, BackupError.NEWER, BackupError.NOT_A_BACKUP)
                    assertTrue("byte $index: $e", e.error in expectedErrors)
                    refused++
                }
            }
        }
        // All but the dates of the entries, and the list that ZIP repeats at the end.
        assertTrue("$refused", refused > backup.size * 3 / 2)
    }

    @Test
    fun `a file cut anywhere before the end of its content is refused`() {
        val backup = backup()
        val manifest = check(backup).manifest
        for (size in backup.indices) {
            try {
                assertEquals(manifest, check(backup.copyOf(size)).manifest)
                // Only the list at the end is cut: two headers of the entries at least remain.
                assertTrue("cut at $size", size > backup.size - 4 * 150)
            } catch (e: BackupException) {
                val isStart = size < 100
                val expected = if (isStart) e.error else BackupError.DAMAGED
                assertEquals("cut at $size", expected, e.error)
            }
        }
    }

    @Test
    fun `another file is not a backup`() {
        assertRefused(BackupError.NOT_A_BACKUP, ByteArray(0))
        assertRefused(BackupError.NOT_A_BACKUP, "%PDF-1.7 and so on".repeat(100).toByteArray())
        assertRefused(BackupError.NOT_A_BACKUP, zip("photo.jpg" to picture))
    }

    @Test
    fun `a newer backup, or a newer page in it, is refused as such`() {
        val header = BackupHeader.ADAPTER.decode(HEADER.encode()).copy(backup_version = 2)
        assertRefused(BackupError.NEWER, zip(HEADER_ENTRY to header.encode()))
        val newerPage = withFooter(PageFile(schema_version = 99).encode())
        assertRefused(BackupError.NEWER, backup(pageFile = newerPage))
    }

    @Test
    fun `what a later version adds without changing the format is ignored`() {
        // Field 100, a text.
        val unknown = "a206".decodeHex().toByteArray() + byteArrayOf(3, 1, 2, 3)
        val manifest = check(backup()).manifest
        val file =
            zip(
                HEADER_ENTRY to HEADER.encode() + unknown,
                pageEntry(PAGE.id) to page,
                asset to picture,
                MANIFEST_ENTRY to manifest.encode() + unknown,
            )
        assertEquals(manifest, check(file).manifest)
    }

    @Test
    fun `an unreadable page, or an asset that is not what its name says, is refused`() {
        assertRefused(BackupError.DAMAGED, backup(pageFile = page.copyOf(page.size - 1)))
        val otherPage = encodePageFile(UUID(1, 1), PageContent(listOf(stroke(0))))
        assertRefused(BackupError.DAMAGED, backup(pageFile = otherPage))

        val manifest = check(backup()).manifest
        val other = "another".toByteArray()
        val entry = SavedEntry(other.size.toLong(), sha256Of(other))
        val lying = manifest.copy(entries = manifest.entries + (asset to entry))
        assertRefused(
            BackupError.DAMAGED,
            zip(
                HEADER_ENTRY to HEADER.encode(),
                pageEntry(PAGE.id) to page,
                asset to other,
                MANIFEST_ENTRY to lying.encode(),
            ),
        )
    }

    @Test
    fun `the entries must be exactly those of the manifest`() {
        val manifest = check(backup()).manifest
        val header = HEADER_ENTRY to HEADER.encode()
        val ink = pageEntry(PAGE.id) to page
        val end = MANIFEST_ENTRY to manifest.encode()
        check(zip(header, ink, asset to picture, end))

        val otherHeader = HEADER_ENTRY to HEADER.copy(createdAt = 1).encode()
        val files =
            mapOf(
                "missing" to zip(header, ink, end),
                "unknown" to zip(header, ink, asset to picture, "damaged/x" to picture, end),
                "no manifest" to zip(header, ink, asset to picture),
                "after the end" to zip(header, ink, asset to picture, end, "damaged/x" to picture),
                "another header" to zip(otherHeader, ink, asset to picture, end),
                "twice" to zip(header, ink, asset to picture, asset to picture, end),
            )
        for ((name, file) in files) {
            assertEquals(name, BackupError.DAMAGED, errorOf(file))
        }
    }

    @Test
    fun `names that go out of a folder are refused, even in the manifest`() {
        val manifest = check(backup()).manifest
        val names =
            listOf("../x", "/x", "a/../../x", "pages//x", "C:\\x", "a\\..\\x", "x\u0000", "", ".x")
        for (name in names + "a".repeat(300)) {
            val listed =
                manifest.copy(
                    entries =
                        manifest.entries +
                            (name to SavedEntry(picture.size.toLong(), sha256Of(picture))),
                )
            val file =
                zip(
                    HEADER_ENTRY to HEADER.encode(),
                    pageEntry(PAGE.id) to page,
                    asset to picture,
                    name to picture,
                    MANIFEST_ENTRY to listed.encode(),
                )
            assertEquals(name, BackupError.DAMAGED, errorOf(file))
        }
    }

    @Test
    fun `an entry that unpacks without end is refused before it fills the memory`() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(HEADER_ENTRY))
            zip.write(HEADER.encode())
            zip.putNextEntry(ZipEntry(pageEntry(PAGE.id)))
            val zeros = ByteArray(1024 * 1024)
            repeat(65) { zip.write(zeros) }
        }
        assertTrue(output.size() < 200_000)
        assertRefused(BackupError.DAMAGED, output.toByteArray())
    }

    @Test
    fun `a page that grew since the check is refused when it is read`() {
        val manifest = check(backup()).manifest
        val grown = backup(pageFile = page + ByteArray(1024 * 1024))
        BackupEntries({ grown.inputStream() }, manifest) {}
            .use { entries ->
                try {
                    entries.read(pageEntry(PAGE.id))
                    fail()
                } catch (e: BackupException) {
                    assertEquals(BackupError.DAMAGED, e.error)
                }
            }
    }

    @Test
    fun `a size that lies is refused`() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val header = HEADER.encode()
            zip.putNextEntry(
                ZipEntry(HEADER_ENTRY).apply {
                    method = ZipEntry.STORED
                    size = header.size.toLong()
                    crc = CRC32().apply { update(header) }.value
                },
            )
            zip.write(header)
        }
        val file = output.toByteArray()
        // The two sizes of the first entry: 2 GB.
        for (offset in listOf(18, 22)) file[offset + 3] = 0x7F
        assertRefused(BackupError.DAMAGED, file)
    }

    @Test
    fun `values that no notebook can have are refused`() {
        val manifest = BackupManifest.ADAPTER.decode(check(backup()).manifest.encode())
        val notebook = manifest.notebooks.single()
        val page = notebook.pages.single()
        val changes =
            mapOf(
                "format" to notebook.copy(default_format = "A3"),
                "id" to notebook.copy(id = "00".decodeHex()),
                "being purged" to notebook.copy(deleted_at = 0),
                "page twice" to notebook.copy(pages = listOf(page, page)),
                "order" to notebook.copy(pages = listOf(page.copy(order_key = "?"))),
                "size" to notebook.copy(pages = listOf(page.copy(width_mm = Float.NaN))),
                "no size" to notebook.copy(pages = listOf(page.copy(height_mm = 0f))),
                "source" to notebook.copy(pages = listOf(page.copy(source_kind = "PDF"))),
                "asset" to
                    notebook.copy(
                        pages = listOf(page.copy(asset_hashes = listOf("00".decodeHex()))),
                    ),
            )
        for ((name, changed) in changes) {
            val bytes = manifest.copy(notebooks = listOf(changed)).encode()
            try {
                decodeManifest(bytes)
                fail(name)
            } catch (e: BackupException) {
                assertEquals(name, BackupError.DAMAGED, e.error)
            }
        }
    }

    @Test
    fun `a file that cannot be read is not called damaged`() {
        val backup = backup()
        val broken =
            object : FilterInputStream(ByteArrayInputStream(backup)) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    if (available() < backup.size / 2) throw IOException("The card was removed")
                    return super.read(bytes, offset, minOf(length, 50))
                }
            }
        assertEquals(BackupError.FILE_UNREADABLE, errorOf { checkBackup({ broken }) })
        assertEquals(
            BackupError.FILE_UNREADABLE,
            errorOf { checkBackup({ throw IOException("No such file") }) },
        )
    }

    private fun backup(
        pageFile: ByteArray = page,
        notebooks: List<SavedNotebook> = this.notebooks,
    ): ByteArray {
        val file = kotlin.io.path.createTempFile().toFile().apply { writeBytes(picture) }
        val output = ByteArrayOutputStream()
        val writer = BackupWriter(output, HEADER) {}
        writer.writePage(PAGE.id, pageFile)
        assertTrue(writer.writeAsset(assetOfEntry(asset)!!, file))
        val expected = writer.finish(notebooks)
        assertEquals(sha256Of(output.toByteArray()), expected.sha256)
        file.delete()
        return output.toByteArray()
    }

    /** ZipOutputStream refuses to write a name twice: they are made one by one. */
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        for ((name, content) in entries) {
            val single = ByteArrayOutputStream()
            val zip = ZipOutputStream(single)
            zip.putNextEntry(ZipEntry(name))
            zip.write(content)
            zip.closeEntry()
            zip.flush()
            output.write(single.toByteArray())
        }
        // The start of the list at the end.
        output.write(byteArrayOf(0x50, 0x4B, 1, 2) + ByteArray(60))
        return output.toByteArray()
    }

    private fun check(file: ByteArray) = checkBackup({ file.inputStream() })

    private fun errorOf(file: ByteArray) = errorOf { check(file) }

    private fun errorOf(action: () -> Unit): BackupError? =
        try {
            action()
            null
        } catch (e: BackupException) {
            e.error
        }

    private fun assertRefused(error: BackupError, file: ByteArray) =
        assertEquals(error, errorOf(file))
}
