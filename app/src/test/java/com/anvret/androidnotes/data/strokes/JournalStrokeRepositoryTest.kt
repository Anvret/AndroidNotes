package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.DamagedFile
import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.proto.JournalRecord
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalStrokeRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, PAGE.notebookId.toString()) }
    private val pageFile by lazy { File(directory, "${PAGE.id}.pb") }
    private val journalFile by lazy { File(directory, "${PAGE.id}.journal") }
    private val corruptFile by lazy { File(directory, "${PAGE.id}.journal.corrupt") }

    @Test
    fun `a page only read keeps no coroutine, one that is written does`() = runTest {
        val job = Job()
        val repository =
            JournalStrokeRepository(
                folder.root,
                StandardTestDispatcher(testScheduler),
                files = DiskFileLayer,
                scope = CoroutineScope(job + StandardTestDispatcher(testScheduler)),
            )
        val pages = List(3) { PAGE.copy(id = UUID(9, it.toLong())) }

        for (page in pages) {
            repository.load(page)
            repository.loadForBackup(page)
        }
        assertEquals(0, job.children.count())

        repository.save(pages[0], add(0))
        runCurrent()
        assertEquals(1, job.children.count())
        assertEquals(listOf(stroke(0)), repository.load(pages[0]).strokes)
        job.cancel()
    }

    @Test
    fun `edits are on disk without waiting and survive a restart`() = runTest {
        val repository = repository()
        val deleted = stroke(0).withDeletedAt(2_000, now = 2_000)

        repository.save(PAGE, add(0))
        repository.save(PAGE, StrokeEdit(listOf(stroke(1)), listOf(DeletionChange(deleted))))
        assertFalse(journalFile.exists())
        runCurrent()

        assertEquals(PageStrokes(listOf(deleted, stroke(1))), reload())
        assertEquals(2, decodeJournal(journalFile.readBytes()).edits.size)
        assertEquals(0, testScheduler.currentTime)
    }

    @Test
    fun `a page without ink is empty and creates no file`() = runTest {
        val repository = repository()

        repository.save(PAGE, StrokeEdit())
        repository.compact(PAGE)
        runCurrent()

        assertEquals(PageStrokes(emptyList()), repository.load(PAGE))
        assertFalse(directory.exists())
    }

    @Test
    fun `compaction moves the journal into the page file`() = runTest {
        val repository = repository()
        repository.save(PAGE, add(0))
        repository.save(PAGE, add(1))

        repository.compact(PAGE)
        runCurrent()

        assertEquals(listOf(pageFile.name), directory.list()?.toList())
        repository.save(PAGE, add(2))
        runCurrent()
        assertEquals(PageStrokes(strokes(0..2)), reload())
    }

    @Test
    fun `a journal over 1 MB is compacted`() = runTest {
        val random = Random(4)
        val values = IntArray(100_000) { random.nextInt() }
        val big = stroke(0, points = StrokePoints(values, values, values))
        val repository = repository()

        repository.save(PAGE, StrokeEdit(added = listOf(big)))
        runCurrent()

        assertFalse(journalFile.exists())
        assertEquals(PageStrokes(listOf(big)), reload())
    }

    @Test
    fun `a crash at any step of a compaction loses nothing`() = runTest {
        // Write the temporary file, rename it, delete the journal.
        for (crashAt in 0..2) {
            for (writtenPart in listOf(0.0, 0.5, 1.0)) {
                directory.deleteRecursively()
                val files = FailingFileLayer()
                val repository = repository(files)
                repository.save(PAGE, add(0))
                repository.compact(PAGE)
                runCurrent()
                repository.save(PAGE, add(1))
                val deleted = stroke(0).withDeletedAt(2_000, now = 2_000)
                repository.save(PAGE, StrokeEdit(deletionChanges = listOf(DeletionChange(deleted))))
                runCurrent()
                val expected = PageStrokes(listOf(deleted, stroke(1)))
                val start = files.operations
                files.failure = { if (it - start >= crashAt) writtenPart else null }

                repository.compact(PAGE)
                runCurrent()

                assertTrue(files.operations > start + crashAt)
                val restarted = repository()
                assertEquals("crash at $crashAt", expected, restarted.load(PAGE))
                restarted.compact(PAGE)
                runCurrent()
                assertEquals(expected, reload())
                assertEquals(listOf(pageFile.name), directory.list()?.toList())
            }
        }
    }

    @Test
    fun `an incomplete last record is dropped and the next edits are kept`() = runTest {
        writeJournal(encodeRecords(listOf(add(0), add(1))).dropLast(1).toByteArray())
        val repository = repository()

        assertEquals(PageStrokes(strokes(0..0)), repository.load(PAGE))
        repository.save(PAGE, add(2))
        runCurrent()

        assertEquals(PageStrokes(listOf(stroke(0), stroke(2))), reload())
        assertFalse(corruptFile.exists())
    }

    @Test
    fun `a corrupted journal is copied before the next edit cuts it`() = runTest {
        val damaged = writeCorruptedJournal()
        val repository = repository()

        assertEquals(PageStrokes(strokes(0..0)), repository.load(PAGE))
        repository.save(PAGE, add(2))
        runCurrent()

        assertEquals(PageStrokes(listOf(stroke(0), stroke(2))), reload())
        assertArrayEquals(damaged, corruptFile.readBytes())
    }

    @Test
    fun `a corrupted journal is copied before a compaction, next to an older copy`() = runTest {
        val damaged = writeCorruptedJournal()
        corruptFile.writeBytes(byteArrayOf(1))

        repository().compact(PAGE)
        runCurrent()

        assertFalse(journalFile.exists())
        assertEquals(PageStrokes(strokes(0..0)), reload())
        assertArrayEquals(byteArrayOf(1), corruptFile.readBytes())
        assertArrayEquals(damaged, File("${corruptFile.path}2").readBytes())
    }

    @Test
    fun `a journal damaged after it was read is copied before a compaction`() = runTest {
        val repository = repository()
        repository.save(PAGE, add(0))
        repository.save(PAGE, add(1))
        runCurrent()
        val damaged = journalFile.readBytes().also { it[it.size - 1]++ }
        journalFile.writeBytes(damaged)

        repository.compact(PAGE)
        runCurrent()

        assertEquals(PageStrokes(strokes(0..0)), reload())
        assertArrayEquals(damaged, corruptFile.readBytes())
    }

    @Test
    fun `an unreadable page file is read-only and never overwritten`() = runTest {
        val valid = encodePageFile(PAGE.id, PageContent(strokes(0..1)))
        val flippedBit = valid.copyOf().also { it[30] = (it[30].toInt() xor 1).toByte() }
        for (bytes in listOf(ByteArray(0), valid.copyOf(valid.size - 1), flippedBit)) {
            directory.deleteRecursively()
            assertNeverOverwritten(bytes, ReadOnlyReason.UNREADABLE)
        }
    }

    @Test
    fun `a page file damaged after it was read is not overwritten by a compaction`() = runTest {
        val repository = repository()
        repository.saveNewPage(PAGE, strokes(0..1))
        repository.load(PAGE)
        val damaged = pageFile.readBytes().also { it[30]++ }
        pageFile.writeBytes(damaged)

        repository.save(PAGE, add(2))
        repository.compact(PAGE)
        runCurrent()

        assertArrayEquals(damaged, pageFile.readBytes())
        assertEquals(PageStrokes(strokes(2..2), ReadOnlyReason.UNREADABLE), reload())
    }

    @Test
    fun `a page file from a newer version is read-only and never overwritten`() = runTest {
        val newer = PageFile(schema_version = SCHEMA_VERSION + 1).encode()
        assertNeverOverwritten(withFooter(newer), ReadOnlyReason.NEWER_VERSION)
    }

    @Test
    fun `a journal record from a newer version makes the page read-only`() = runTest {
        val newer = JournalRecord(schema_version = SCHEMA_VERSION + 1).encode()
        val crc = CRC32().apply { update(newer) }.value.toInt()
        val header = ByteBuffer.allocate(8).putInt(newer.size).putInt(crc).array()
        val journal = encodeRecords(listOf(add(0))) + header + newer
        writeJournal(journal)
        val repository = repository()

        assertEquals(
            PageStrokes(strokes(0..0), ReadOnlyReason.NEWER_VERSION),
            repository.load(PAGE),
        )
        repository.save(PAGE, add(1))
        repository.compact(PAGE)
        runCurrent()

        assertArrayEquals(journal, journalFile.readBytes())
        assertFalse(corruptFile.exists())
        assertEquals(setOf(PAGE.id), repository.unsavedPages.value)
    }

    @Test
    fun `edits wait in memory while the disk is full, then are saved`() = runTest {
        // Whatever part of the records is written before the failure.
        for (writtenPart in listOf(0.0, 0.3, 0.7, 1.0)) {
            directory.deleteRecursively()
            val files = FailingFileLayer()
            val repository = repository(files)
            repository.save(PAGE, add(0))
            runCurrent()

            files.failure = { writtenPart }
            repository.save(PAGE, add(1))
            repository.save(PAGE, add(2))
            runCurrent()
            repository.compact(PAGE)
            advanceTimeBy(10_000)

            assertEquals(setOf(PAGE.id), repository.unsavedPages.value)
            assertEquals(PageStrokes(strokes(0..2)), repository.load(PAGE))

            files.failure = { null }
            advanceTimeBy(2_000)

            assertEquals(emptySet<UUID>(), repository.unsavedPages.value)
            assertEquals(PageStrokes(strokes(0..2)), reload())
            assertEquals(3, decodeJournal(journalFile.readBytes()).edits.size)
        }
    }

    @Test
    fun `a page that cannot be written does not block the others`() = runTest {
        val other = PAGE.copy(id = UUID(1, 1))
        directory.mkdirs()
        pageFile.writeBytes(byteArrayOf(1))
        val repository = repository()

        repository.save(PAGE, add(0))
        repository.save(other, add(1))
        runCurrent()

        assertEquals(setOf(PAGE.id), repository.unsavedPages.value)
        assertEquals(PageStrokes(strokes(1..1)), reload(other))
    }

    @Test
    fun `a page has ink from the first edit, even if it is not on disk or is deleted since`() =
        runTest {
            val deleted = stroke(0).withDeletedAt(2_000, now = 2_000)
            val fullDisk =
                object : FileLayer by DiskFileLayer {
                    override fun append(file: File, offset: Long, bytes: ByteArray) =
                        throw IOException("No space left on device")
                }
            val waiting = repository(fullDisk)
            assertFalse(waiting.hasInk(PAGE))
            waiting.save(PAGE, StrokeEdit(added = listOf(deleted)))
            assertTrue(waiting.hasInk(PAGE))
            assertFalse(repository().hasInk(PAGE))

            val saved = repository()
            saved.save(PAGE, StrokeEdit(added = listOf(deleted)))
            runCurrent()
            assertTrue(journalFile.exists())
            assertTrue(repository().hasInk(PAGE))
            saved.compact(PAGE)
            runCurrent()
            assertFalse(journalFile.exists())
            assertTrue(repository().hasInk(PAGE))
        }

    @Test
    fun `the strokes of a new page are on disk at once and can be edited`() = runTest {
        val repository = repository()

        repository.saveNewPage(PAGE, strokes(0..1))
        assertEquals(PageStrokes(strokes(0..1)), reload())

        repository.save(PAGE, add(2))
        runCurrent()
        assertEquals(PageStrokes(strokes(0..2)), reload())
    }

    @Test
    fun `the newest state of an image wins, before and after a compaction`() = runTest {
        val repository = repository()
        val moved = image(0).changedTo(image(0).copy(centerX = 5), DEVICE_ID, now = 2_000)
        val erased = image(1).changedTo(image(1).copy(deletedAt = 3_000), DEVICE_ID, now = 3_000)
        repository.save(PAGE, StrokeEdit(images = listOf(image(1), image(0))))
        repository.save(PAGE, StrokeEdit(added = listOf(stroke(0)), images = listOf(moved)))
        repository.save(PAGE, StrokeEdit(images = listOf(erased, image(0))))
        val expected = PageStrokes(strokes(0..0), images = listOf(moved, erased))
        assertEquals(expected, repository.load(PAGE))
        runCurrent()
        assertEquals(expected, reload())

        repository.compact(PAGE)
        runCurrent()
        assertFalse(journalFile.exists())
        assertEquals(expected, reload())

        // Older than what the page file has.
        repository.save(PAGE, StrokeEdit(images = listOf(image(0))))
        runCurrent()
        assertEquals(expected, reload())
    }

    @Test
    fun `a page that only has an image has received ink`() = runTest {
        repository().saveNewPage(PAGE, emptyList(), listOf(image(0)))

        assertTrue(repository().hasInk(PAGE))
        assertEquals(PageStrokes(emptyList(), images = listOf(image(0))), reload())
    }

    @Test
    fun `the ink version changes once an edit is on disk, and survives a restart`() = runTest {
        val files = FailingFileLayer()
        val repository = repository(files)
        val versions = mutableListOf<String>()
        backgroundScope.launch { repository.inkVersions(PAGE).collect { versions += it } }
        runCurrent()
        assertEquals(1, versions.size)

        files.failure = { 0.0 }
        repository.save(PAGE, add(0))
        runCurrent()
        assertEquals(1, versions.size)

        files.failure = { null }
        advanceTimeBy(2_000)
        assertEquals(2, versions.size)
        repository.save(PAGE, add(1))
        runCurrent()

        assertEquals(3, versions.distinct().size)
        assertEquals(versions.last(), repository().inkVersions(PAGE).first())
    }

    @Test
    fun `appends and compactions of a page never overlap`() = runBlocking {
        val count = 60
        val files = OverlapDetector(expectedEdits = count)
        val repository = JournalStrokeRepository(folder.root, Dispatchers.IO, files)

        repeat(count) {
            repository.save(PAGE, add(it))
            repository.compact(PAGE)
            if (it % 10 == 0) repository.load(PAGE)
        }
        withTimeout(30_000) { files.allAppended.await() }

        assertEquals(PageStrokes(strokes(0 until count)), repository.load(PAGE))
        assertEquals(1, files.maxActive.get())
    }

    @Test
    fun `a deleted notebook loses its files and nothing writes them again`() = runTest {
        val other = PAGE.copy(id = UUID(1, 1), notebookId = UUID(2, 2))
        val repository = repository()
        repository.save(PAGE, add(0))
        repository.save(other, add(1))
        runCurrent()
        corruptFile.writeBytes(byteArrayOf(1))

        repository.save(PAGE, add(2))
        repository.deleteNotebook(PAGE.notebookId)
        repository.save(PAGE, add(3))
        repository.compact(PAGE)
        runCurrent()

        assertFalse(directory.exists())
        assertEquals(PageStrokes(strokes(1..1)), reload(other))
    }

    @Test
    fun `deleting a notebook ends the retries of its unsaved pages`() = runTest {
        val files = FailingFileLayer()
        val repository = repository(files)
        files.failure = { 0.0 }
        repository.save(PAGE, add(0))
        runCurrent()
        assertEquals(setOf(PAGE.id), repository.unsavedPages.value)
        files.failure = { null }

        repository.deleteNotebook(PAGE.notebookId)
        advanceTimeBy(5_000)

        assertEquals(emptySet<UUID>(), repository.unsavedPages.value)
        assertFalse(directory.exists())
    }

    @Test
    fun `a merge goes after the edits not on disk yet, and into the page file`() = runTest {
        val repository = repository()
        repository.save(PAGE, add(0))
        val erased = stroke(0).withDeletedAt(2_000, now = 2_000)
        val expected = PageStrokes(listOf(erased, stroke(1)), images = listOf(image(0)))

        assertEquals(expected, repository.merge(PAGE, expected))

        assertEquals(expected, reload())
        assertEquals(listOf(pageFile.name), directory.list()?.toList())
        // The page can still be written on.
        repository.save(PAGE, add(2))
        runCurrent()
        assertEquals(expected.strokes + stroke(2), reload().strokes)
    }

    @Test
    fun `merging what a page already has writes nothing`() = runTest {
        val files = FailingFileLayer()
        val repository = repository(files)
        assertEquals(
            PageStrokes(emptyList()),
            repository.merge(PAGE, PageStrokes(emptyList())),
        )
        assertFalse(directory.exists())
        repository.save(PAGE, add(0))
        runCurrent()
        val operations = files.operations

        repository.merge(PAGE, PageStrokes(strokes(0..0)))

        assertEquals(operations, files.operations)
    }

    @Test
    fun `a crash at any step of a merge leaves the old page or the merged one`() = runTest {
        for (crashAt in 0..2) {
            for (writtenPart in listOf(0.0, 0.5, 1.0)) {
                directory.deleteRecursively()
                val files = FailingFileLayer()
                val repository = repository(files)
                repository.saveNewPage(PAGE, strokes(0..0))
                repository.save(PAGE, add(1))
                runCurrent()
                val start = files.operations
                files.failure = { if (it - start >= crashAt) writtenPart else null }
                val copy = PageStrokes(strokes(2..2))

                val result = runCatching { repository.merge(PAGE, copy) }

                // Only the journal stays in the last case: the merged ink is saved.
                assertEquals(crashAt < 2, result.exceptionOrNull() is IOException)
                val restarted = repository()
                val left = restarted.load(PAGE)
                assertEquals(PageStrokes(strokes(0..(if (crashAt < 2) 1 else 2))), left)
                restarted.merge(PAGE, copy)
                assertEquals(PageStrokes(strokes(0..2)), reload())
            }
        }
    }

    @Test
    fun `strokes are still saved after a merge that could not delete the journal`() = runTest {
        val files = FailingFileLayer()
        val repository = repository(files)
        repository.saveNewPage(PAGE, strokes(0..0))
        repository.save(PAGE, add(1))
        runCurrent()
        val start = files.operations
        files.failure = { if (it - start >= 2) 0.0 else null }
        repository.merge(PAGE, PageStrokes(strokes(2..2)))
        files.failure = { null }

        repository.save(PAGE, add(3))
        runCurrent()
        assertTrue(journalFile.exists())
        assertEquals(PageStrokes(strokes(0..3)), reload())

        repository.compact(PAGE)
        runCurrent()
        assertFalse(journalFile.exists())
        assertEquals(PageStrokes(strokes(0..3)), reload())
    }

    @Test
    fun `a damaged journal is copied before a merge replaces it`() = runTest {
        val bytes = writeCorruptedJournal()

        repository().merge(PAGE, PageStrokes(strokes(3..3)))

        assertEquals(PageStrokes(listOf(stroke(0), stroke(3))), reload())
        assertArrayEquals(bytes, corruptFile.readBytes())
    }

    @Test
    fun `a merge refuses a page that this app can only read`() = runTest {
        writeJournal(encodeRecords(listOf(add(2))))
        val journal = journalFile.readBytes()
        val bytes = encodePageFile(PAGE.id, PageContent(strokes(0..0))).also { it[3]++ }
        pageFile.writeBytes(bytes)

        val result = runCatching { repository().merge(PAGE, PageStrokes(strokes(1..1))) }

        assertTrue(result.exceptionOrNull() is PageReadOnlyException)
        assertArrayEquals(bytes, pageFile.readBytes())
        assertArrayEquals(journal, journalFile.readBytes())
    }

    @Test
    fun `a deleted notebook takes ink again once it is allowed`() = runTest {
        val repository = repository()
        repository.save(PAGE, add(0))
        repository.deleteNotebook(PAGE.notebookId)
        val copy = PageStrokes(strokes(1..1))
        assertTrue(runCatching { repository.merge(PAGE, copy) }.isFailure)
        assertFalse(directory.exists())

        repository.allowNotebook(PAGE.notebookId)
        repository.merge(PAGE, copy)
        repository.save(PAGE, add(2))
        runCurrent()

        assertEquals(PageStrokes(strokes(1..2)), reload())
    }

    private fun TestScope.repository(files: FileLayer = DiskFileLayer) =
        JournalStrokeRepository(
            folder.root,
            StandardTestDispatcher(testScheduler),
            files,
            // Cancelled at the end of the test, or a page that is never saved would retry forever.
            backgroundScope,
        )

    /** Reads the page as the app does after a restart. */
    private suspend fun TestScope.reload(page: Page = PAGE): PageStrokes = repository().load(page)

    private suspend fun TestScope.assertNeverOverwritten(bytes: ByteArray, reason: ReadOnlyReason) {
        writeJournal(encodeRecords(listOf(add(2))))
        pageFile.writeBytes(bytes)
        val repository = repository()

        assertEquals(PageStrokes(strokes(2..2), reason), repository.load(PAGE))
        // An empty page at the end of a notebook is removed: this one must not look empty.
        assertTrue(repository.hasInk(PAGE))
        // Alone first: a compaction does not start after an edit that cannot be written.
        repository.compact(PAGE)
        runCurrent()
        repository.save(PAGE, add(3))
        repository.compact(PAGE)
        runCurrent()

        assertArrayEquals(bytes, pageFile.readBytes())
        assertEquals(1, decodeJournal(journalFile.readBytes()).edits.size)
        assertEquals(setOf(PAGE.id), repository.unsavedPages.value)
    }

    // Backup and restore.

    @Test
    fun `a backup gets the edits still in memory, and the damaged files as they are`() = runTest {
        val repository = repository()
        repository.save(PAGE, add(0))
        val stored = repository.loadForBackup(PAGE)
        assertEquals(PageStrokes(strokes(0..0)), stored.content)
        assertTrue(stored.damagedFiles.isEmpty())
        runCurrent()

        val journal = writeCorruptedJournal()
        val cut = repository().loadForBackup(PAGE)
        assertEquals(PageStrokes(strokes(0..0)), cut.content)
        assertEquals(PageFileKind.JOURNAL, cut.damagedFiles.single().kind)
        assertArrayEquals(journal, cut.damagedFiles.single().bytes)

        pageFile.writeBytes(byteArrayOf(1, 2, 3))
        val unreadable = repository().loadForBackup(PAGE)
        assertEquals(ReadOnlyReason.UNREADABLE, unreadable.content.readOnly)
        assertEquals(
            listOf(PageFileKind.PAGE, PageFileKind.JOURNAL),
            unreadable.damagedFiles.map { it.kind },
        )
        assertArrayEquals(byteArrayOf(1, 2, 3), unreadable.damagedFiles.first().bytes)
    }

    @Test
    fun `a damaged page file is replaced under its journal, whatever step the app is killed at`() =
        runTest {
            val erased = stroke(0).withDeletedAt(5_000, now = 5_000)
            // The strokes 0 to 2 were in the page file. Its copy is older: it has no stroke 2.
            val journal =
                encodeRecords(
                    listOf(add(3), StrokeEdit(deletionChanges = listOf(DeletionChange(erased)))),
                )
            val copy = PageStrokes(strokes(0..1))
            val repaired = PageStrokes(listOf(erased, stroke(1), stroke(3)))
            val damaged = encodePageFile(PAGE.id, PageContent(strokes(0..2))).also { it[40]++ }
            var failFrom = 0
            var operations: Int
            do {
                directory.deleteRecursively()
                writeJournal(journal)
                pageFile.writeBytes(damaged)
                val files = FailingFileLayer { if (it >= failFrom) 0.5 else null }
                val result = runCatching { repository(files).replaceDamaged(PAGE, copy) }

                val left = reload()
                if (result.isFailure) assertTrue(result.exceptionOrNull() is IOException)
                if (left.readOnly != null) assertArrayEquals(damaged, pageFile.readBytes())
                else assertEquals(repaired, left)
                assertEquals(repaired, repository().replaceDamaged(PAGE, copy))
                assertEquals(repaired, reload())
                assertArrayEquals(damaged, File("${pageFile.path}.corrupt").readBytes())
                assertFalse(File("${pageFile.path}.corrupt2").exists())
                failFrom++
                operations = files.operations
            } while (operations > failFrom - 1)
            assertTrue(failFrom >= 4)
        }

    @Test
    fun `a page from a newer version is never replaced, nor one that the disk refuses to read`() =
        runTest {
            val newer = withFooter(PageFile(schema_version = 99).encode())
            val copy = PageStrokes(strokes(0..1))
            directory.mkdirs()
            pageFile.writeBytes(newer)
            assertFails { repository().replaceDamaged(PAGE, copy) }
            assertArrayEquals(newer, pageFile.readBytes())

            val good = encodePageFile(PAGE.id, PageContent(strokes(0..3)))
            pageFile.writeBytes(good)
            val broken =
                object : FileLayer by DiskFileLayer {
                    override fun read(file: File) =
                        if (file == pageFile) throw IOException("I/O error")
                        else DiskFileLayer.read(file)
                }
            assertFails { repository(broken).replaceDamaged(PAGE, copy) }
            assertArrayEquals(good, pageFile.readBytes())
            // Then only merged.
            assertEquals(PageStrokes(strokes(0..3)), repository().replaceDamaged(PAGE, copy))
        }

    @Test
    fun `the edits waiting on a damaged page go over its copy`() = runTest {
        val repository = repository()
        repository.saveNewPage(PAGE, strokes(0..0))
        pageFile.writeBytes(byteArrayOf(1))
        repository.save(PAGE, add(2))
        runCurrent()
        assertEquals(setOf(PAGE.id), repository.unsavedPages.value)

        repository.replaceDamaged(PAGE, PageStrokes(strokes(0..1)))

        assertEquals(emptySet<UUID>(), repository.unsavedPages.value)
        assertEquals(PageStrokes(strokes(0..2)), reload())
    }

    @Test
    fun `damaged files are given back to a page without any, never over others`() = runTest {
        val journal = writeCorruptedJournal()
        directory.deleteRecursively()
        val damaged =
            listOf(
                DamagedFile(PageFileKind.PAGE, byteArrayOf(1)),
                DamagedFile(PageFileKind.JOURNAL, journal),
            )
        // Killed after the first file.
        val killed = repository(FailingFileLayer { if (it >= 2) 0.0 else null })
        assertFails { killed.saveDamagedPage(PAGE, damaged) }

        repository().saveDamagedPage(PAGE, damaged)
        assertEquals(PageStrokes(strokes(0..0), ReadOnlyReason.UNREADABLE), reload())
        assertArrayEquals(journal, journalFile.readBytes())

        val other = listOf(DamagedFile(PageFileKind.JOURNAL, byteArrayOf(9)))
        assertFails { repository().saveDamagedPage(PAGE, other) }
        assertArrayEquals(journal, journalFile.readBytes())
    }

    private suspend fun assertFails(action: suspend () -> Unit) {
        try {
            action()
        } catch (_: IOException) {
            return
        }
        throw AssertionError("It should have failed")
    }

    private fun writeJournal(bytes: ByteArray) {
        directory.mkdirs()
        journalFile.writeBytes(bytes)
    }

    /** Writes three edits, the second of which is damaged. */
    private fun writeCorruptedJournal(): ByteArray {
        val bytes = encodeRecords(listOf(add(0), add(1), add(2)))
        bytes[encodeRecords(listOf(add(0), add(1))).size - 1]++
        writeJournal(bytes)
        assertNotNull(decodeJournal(bytes).takeIf { it.isCorrupted })
        return bytes
    }

    private fun add(number: Int) = StrokeEdit(added = listOf(stroke(number)))

    private fun strokes(numbers: IntRange): List<Stroke> = numbers.map { stroke(it) }

    /** Counts the operations that run at the same time. */
    private class OverlapDetector(private val expectedEdits: Int) : FileLayer {
        private val active = AtomicInteger()
        private val appended = AtomicInteger()
        val maxActive = AtomicInteger()
        val allAppended = CompletableDeferred<Unit>()

        override fun read(file: File) = track { DiskFileLayer.read(file) }

        override fun write(file: File, bytes: ByteArray) = track {
            DiskFileLayer.write(file, bytes)
        }

        override fun write(file: File, content: InputStream) = track {
            DiskFileLayer.write(file, content)
        }

        override fun append(file: File, offset: Long, bytes: ByteArray) = track {
            DiskFileLayer.append(file, offset, bytes)
            val count = appended.addAndGet(decodeJournal(bytes).edits.size)
            if (count == expectedEdits) allAppended.complete(Unit)
        }

        override fun replace(source: File, target: File) = track {
            DiskFileLayer.replace(source, target)
        }

        override fun delete(file: File) = track { DiskFileLayer.delete(file) }

        override fun list(directory: File) = track { DiskFileLayer.list(directory) }

        private fun <T> track(operation: () -> T): T {
            val now = active.incrementAndGet()
            maxActive.accumulateAndGet(now, ::maxOf)
            Thread.sleep(1)
            return operation().also { active.decrementAndGet() }
        }
    }
}
