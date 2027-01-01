package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.readPageFile
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.data.toModel
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupCreatorTest {
    @get:Rule val folder = TemporaryFolder()

    private val second = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
    private val other = NOTEBOOK.copy(id = UUID(2, 1), title = "Other", createdAt = 2)
    private val otherPage = PAGE.copy(id = UUID(2, 2), notebookId = other.id)

    // While the user goes on.

    @Test
    fun `a stroke still in memory is in the backup`() = runTest {
        val device = device()
        device.app.strokes.save(PAGE, StrokeEdit(listOf(stroke(4))))

        val backup = device.backUp()

        assertEquals(listOf(stroke(0), stroke(4)), backup.ink(PAGE))
    }

    @Test
    fun `what changes during a backup leaves each page whole`() = runTest {
        val device = device()
        var isFirst = true
        device.afterRead = {
            if (isFirst) {
                isFirst = false
                // Once the first page is read: on it, then on the next ones.
                device.app.strokes.save(PAGE, StrokeEdit(listOf(stroke(4))))
                device.app.strokes.save(second, StrokeEdit(listOf(stroke(5))))
                device.dao.delete(NOTEBOOK.id, now = 7_000)
                val added = PAGE.copy(id = UUID(1, 9), orderKey = FractionalIndex("a5"))
                device.put(notebook(device.row(NOTEBOOK.id), added to listOf(stroke(6))))
                val created = NOTEBOOK.copy(id = UUID(3, 1))
                device.put(
                    notebook(
                        created,
                        PAGE.copy(id = UUID(3, 2), notebookId = created.id) to listOf(),
                    ),
                )
            }
        }

        val backup = device.backUp()

        val manifest = backup.check().manifest
        assertEquals(listOf(stroke(0)), backup.ink(PAGE))
        assertEquals(listOf(stroke(1), stroke(5)), backup.ink(second))
        val saved = manifest.notebooks.associateBy { it.notebook.id }
        assertEquals(setOf(NOTEBOOK.id, other.id, UUID(3, 1)), saved.keys)
        val first = saved.getValue(NOTEBOOK.id)
        assertEquals(7_000L, first.notebook.deletedAt)
        assertEquals(listOf(PAGE.id, second.id, UUID(1, 9)), first.pages.map { it.page.id })
    }

    @Test
    fun `a notebook purged during the backup is left out, never saved without its ink`() = runTest {
        for (moment in 1..2) {
            val device = device("$moment")
            val hash = device.addAsset("photo $moment", PAGE)
            var reads = 0
            device.afterRead = {
                if (++reads == moment) {
                    device.dao.delete(NOTEBOOK.id, now = 7_000)
                    // Not started from here: the page being read holds the page actions.
                    device.app.purge.emptyTrash()
                }
            }
            val backups = MemoryFolder()

            val created = device.app.creator.create(backups, isAutomatic = false) {}

            assertFalse(device.assetFile(hash).isFile)
            val manifest = backups.files.values.single().check().manifest
            assertEquals(listOf(other.id), manifest.notebooks.map { it.notebook.id })
            assertEquals(emptyList<BackupNote>(), created.report.notes)
        }
    }

    @Test
    fun `an asset purged after its pages were read is not told as missing`() = runTest {
        val device = device()
        val hash = device.addAsset("photo", PAGE)
        val backups = MemoryFolder()
        var isPurged = false

        val created =
            device.app.creator.create(backups, isAutomatic = false) {
                if (it.step == BackupStep.WRITING_ASSETS && !isPurged) {
                    isPurged = true
                    device.assetFile(hash).delete()
                    device.dao.notebooks -= NOTEBOOK.id
                }
            }

        assertTrue(isPurged)
        assertEquals(emptyList<BackupNote>(), created.report.notes)
        assertEquals(listOf(stroke(0)), backups.files.values.single().ink(PAGE))
    }

    @Test
    fun `a page that is moved during the backup is there once`() = runTest {
        val device = device()
        var reads = 0
        device.afterRead = {
            if (++reads == 1) {
                val row = device.dao.pages.value.getValue(PAGE.id)
                device.dao.updatePage(row.copy(orderKey = "a7", updatedAt = 8_000))
            }
        }

        val pages = device.backUp().check().manifest.notebooks.first().pages

        assertEquals(setOf(PAGE.id, second.id), pages.map { it.page.id }.toSet())
        assertEquals(2, pages.size)
    }

    @Test
    fun `a page that the disk does not give back is told as missing, not as saved`() = runTest {
        val device = device()
        device.files.unreadable = setOf(device.pageFile(PAGE))
        val backups = MemoryFolder()

        val report = device.app.creator.create(backups, isAutomatic = false) {}.report

        assertEquals(listOf(BackupNote(BackupNoteKind.NOT_SAVED, "Maths")), report.notes)
        assertFalse(report.isComplete)
        assertEquals(listOf(stroke(1)), backups.files.values.single().ink(second))
    }

    // In the folder.

    @Test
    fun `a backup made by hand and an automatic one have their names and their mark`() = runTest {
        val device = device()
        val backups = MemoryFolder()
        for (isAutomatic in listOf(true, false)) {
            device.app.creator.create(backups, isAutomatic) {}
        }

        val names = backups.files.keys.toList()
        assertTrue(names[0], Regex("AndroidNotes auto [\\d. -]{19}\\.zip").matches(names[0]))
        assertTrue(names[1], Regex("AndroidNotes [\\d. -]{19}\\.zip").matches(names[1]))
        val marks =
            backups.files.values.map { file ->
                readHeader { file.inputStream() }.isAutomatic
            }
        assertEquals(listOf(true, false), marks)
    }

    @Test
    fun `a backup never replaces another file`() = runTest {
        val device = device()
        val backups = MemoryFolder()
        val first = device.backUp(backups)
        device.app.strokes.save(PAGE, StrokeEdit(listOf(stroke(4))))

        device.backUp(backups)

        assertEquals(2, backups.files.size)
        assertArrayEquals(first, backups.files.values.first())
        assertEquals(listOf(stroke(0), stroke(4)), backups.files.values.last().ink(PAGE))
    }

    @Test
    fun `a folder that cannot rename, or that changes the names, still gets a whole backup`() =
        runTest {
            val device = device()
            val folders =
                listOf(
                    MemoryFolder().apply { canRename = false },
                    MemoryFolder().apply { changeName = { "$it.bin" } },
                    // It renames, but keeps the end of the old name.
                    MemoryFolder().apply {
                        var names = 0
                        changeName = { if (++names == 2) "$it.tmp" else it }
                    },
                )
            for (backups in folders) {
                val created = device.app.creator.create(backups, isAutomatic = false) {}

                assertEquals(setOf(created.report.fileName), backups.files.keys)
                assertFalse(BackupNames.isTemporary(created.report.fileName))
                assertEquals(listOf(stroke(0)), backups.files.values.single().ink(PAGE))
            }
        }

    @Test
    fun `a folder that does not keep what was written gets no backup`() = runTest {
        val device = device()
        val changes: List<(ByteArray) -> ByteArray> =
            listOf(
                { ByteArray(0) },
                { it.copyOf(it.size - 1) },
                // The date of an entry: a restore would not even see it.
                { bytes -> bytes.copyOf().also { it[11]++ } },
            )
        for (change in changes) {
            val backups = MemoryFolder().apply { changeContent = change }
            assertEquals(BackupError.CHECK_FAILED, device.errorOf(backups))
            assertTrue(backups.files.isEmpty())
        }
    }

    @Test
    fun `a folder that is slow to keep a file is read again`() = runTest {
        val backups = MemoryFolder()
        lateinit var whole: ByteArray
        backups.changeContent = { bytes ->
            whole = bytes
            bytes.copyOf(bytes.size / 2)
        }
        val creating = async { device().app.creator.create(backups, isAutomatic = false) {} }
        runCurrent()
        val (name, _) = backups.files.entries.single()
        backups.files[name] = whole

        creating.await()
        assertArrayEquals(whole, backups.files.values.single())
    }

    @Test
    fun `a failure at any step leaves the folder as it was`() = runTest {
        for (message in listOf("write failed: ENOSPC (No space left on device)", "I/O error")) {
            for (canRename in listOf(true, false)) {
                val device = device("${message.length} $canRename")
                val older = device.backUp()
                var step = 0
                while (true) {
                    val backups = MemoryFolder()
                    backups.files["older.zip"] = older
                    backups.canRename = canRename
                    var changes = 0
                    // Once, like a full disk: what is deleted gives room back.
                    backups.onChange = { if (changes++ == step) throw IOException(message) }
                    val error = device.errorOf(backups)
                    assertArrayEquals(older, backups.files["older.zip"])
                    if (error == null) {
                        assertEquals(2, backups.files.size - backups.temporaryNames().size)
                        backups.newFiles().forEach { it.check() }
                        if (changes <= step) break
                    } else {
                        val isFull = "ENOSPC" in message
                        val expected = if (isFull) BackupError.FULL else BackupError.STORAGE
                        assertEquals("step $step", expected, error)
                        assertEquals("step $step", setOf("older.zip"), backups.files.keys)
                    }
                    step++
                }
                assertTrue("$step steps", step > 4)
            }
        }
    }

    @Test
    fun `an app killed at any step leaves no file that looks complete and is not`() = runTest {
        val device = device()
        var step = 0
        while (true) {
            val backups = MemoryFolder()
            var changes = 0
            backups.onChange = { if (changes++ >= step) throw IOException("killed") }
            val error = device.errorOf(backups)
            for (name in backups.files.keys - backups.temporaryNames()) {
                backups.files.getValue(name).check()
            }

            // The day after, the next one also cleans up.
            backups.onChange = {}
            device.now += 1.days.inWholeMilliseconds
            device.backUp(backups)
            assertEquals("step $step", emptySet<String>(), backups.temporaryNames())
            backups.files.values.forEach { it.check() }
            if (error == null && changes <= step) break
            step++
        }
        assertTrue("$step steps", step > 4)
    }

    @Test
    fun `a cancelled backup leaves nothing`() = runTest {
        val device = device()
        device.addAsset("photo", PAGE)
        for (canRename in listOf(true, false)) {
            // A folder that cannot rename also checks a copy with the final name.
            for (isCopy in listOf(false, true)) {
                for (step in BackupStep.entries.take(4)) {
                    if (isCopy && step != BackupStep.CHECKING) continue
                    val backups = MemoryFolder()
                    backups.canRename = canRename
                    lateinit var creating: Deferred<*>
                    creating = async {
                        device.app.creator.create(backups, isAutomatic = false) {
                            val hasCopy = backups.files.keys.any { !BackupNames.isTemporary(it) }
                            if (it.step == step && hasCopy == isCopy) creating.cancel()
                        }
                    }
                    val error = runCatching { creating.await() }.exceptionOrNull()

                    val case = "$step, copy: $isCopy, rename: $canRename"
                    if (canRename && isCopy) {
                        assertEquals(case, null, error)
                        continue
                    }
                    assertTrue(case, error is CancellationException)
                    assertEquals(case, emptySet<String>(), backups.files.keys)
                }
            }
        }
    }

    @Test
    fun `a folder removed during the backup is told, and so is an app without any notebook`() =
        runTest {
            val device = device()
            val gone = MemoryFolder()
            var changes = 0
            gone.onChange = { if (++changes == 2) gone.isGone = true }
            assertTrue(
                device.errorOf(gone) in setOf(BackupError.STORAGE, BackupError.FOLDER_MISSING),
            )

            val empty = MemoryFolder()
            val device2 = TestDevice(this, File(folder.root, "empty"))
            assertEquals(BackupError.NOTHING_TO_SAVE, device2.errorOf(empty))
            assertTrue(empty.files.isEmpty())
        }

    @Test
    fun `the state changes with the rows and the ink, and with nothing else`() = runTest {
        val device = device()
        val first = device.app.creator.currentState()
        device.backUp()
        assertEquals(first, device.app.creator.currentState())
        device.restart()
        assertEquals(first, device.app.creator.currentState())

        device.app.strokes.save(second, StrokeEdit(listOf(stroke(9))))
        runCurrent()
        val inked = device.app.creator.currentState()
        assertNotEquals(first, inked)
        device.dao.delete(other.id, now = 9_000)
        assertNotEquals(inked, device.app.creator.currentState())
    }

    @Test
    fun `only old temporary files are abandoned, whatever was added to their name`() {
        val zone = ZoneOffset.UTC
        val name = BackupNames.temporary(BackupNames.backup(0, isAutomatic = true, zone))
        assertEquals("AndroidNotes auto 1970-01-01 00.00.00.zip.tmp", name)
        val dayLater = 24.hours.inWholeMilliseconds
        assertTrue(BackupNames.isAbandoned(name, dayLater, zone))
        assertTrue(BackupNames.isAbandoned("$name.bin", dayLater, zone))
        val numbered = name.replace(".zip.tmp", ".zip (1).tmp")
        assertTrue(BackupNames.isTemporary(numbered))
        assertTrue(BackupNames.isAbandoned(numbered, dayLater, zone))
        assertFalse(BackupNames.isAbandoned(name, dayLater - 1, zone))
        for (others in listOf(name.removeSuffix(".tmp"), "photo.tmp", "My $name")) {
            assertFalse(others, BackupNames.isAbandoned(others, dayLater * 9, zone))
        }
    }

    private fun MemoryFolder.temporaryNames() = files.keys.filter(BackupNames::isTemporary).toSet()

    private fun MemoryFolder.newFiles() =
        files.filterKeys { it != "older.zip" && !BackupNames.isTemporary(it) }.values

    private suspend fun TestDevice.errorOf(folder: MemoryFolder): BackupError? =
        try {
            app.creator.create(folder, isAutomatic = false) {}
            null
        } catch (e: IOException) {
            assertTrue(e !is BackupException || e.error != BackupError.DAMAGED)
            e.toBackupError()
        }

    private fun TestDevice.row(id: UUID) = dao.notebooks.getValue(id).toModel()

    private fun ByteArray.check() = checkBackup({ inputStream() })

    private fun ByteArray.ink(page: Page): List<Stroke> =
        BackupEntries({ inputStream() }, check().manifest) {}
            .use { readPageFile(it.read(pageEntry(page.id)), page.id).strokes }

    private suspend fun TestScope.device(name: String = "device") =
        TestDevice(this, File(folder.root, name)).apply {
            put(
                notebook(NOTEBOOK, PAGE to listOf(stroke(0)), second to listOf(stroke(1))),
                notebook(other, otherPage to listOf(stroke(2))),
            )
        }
}
