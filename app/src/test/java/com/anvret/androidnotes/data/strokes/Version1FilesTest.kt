package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The notes written by version 1 of the app, see `resources/page-v1/README.md`. */
class Version1FilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, PAGE.notebookId.toString()) }
    private val pageFile by lazy { File(directory, "${PAGE.id}.pb") }
    private val journalFile by lazy { File(directory, "${PAGE.id}.journal") }

    @Test
    fun `every stroke is read as it was saved, and reading changes no file`() =
        forEachSample { sample ->
            val before = directory.listFiles()!!.associate { it.name to it.readBytes() }

            assertEquals(sample.name, PageStrokes(sample.strokes), repository().load(PAGE))

            val after = directory.listFiles()!!.associate { it.name to it.readBytes() }
            assertEquals(sample.name, before.keys, after.keys)
            for ((name, bytes) in before) assertArrayEquals(name, bytes, after[name])
        }

    @Test
    fun `an image is added to an old page, whose strokes stay the same`() =
        forEachSample { sample ->
            val expected = PageStrokes(sample.strokes, images = listOf(image(0)))
            val repository = repository()

            repository.save(PAGE, StrokeEdit(images = listOf(image(0))))
            runCurrent()
            assertEquals(sample.name, expected, repository().load(PAGE))

            repository.compact(PAGE)
            runCurrent()
            assertEquals(sample.name, expected, repository().load(PAGE))
            assertEquals(2, schemaVersion())
        }

    @Test
    fun `another copy is merged into an old page and its journal`() = forEachSample { sample ->
        val expected = PageStrokes((sample.strokes + added).sortedWith(Stroke.DRAWING_ORDER))

        assertEquals(sample.name, expected, repository().merge(PAGE, PageStrokes(listOf(added))))

        assertEquals(sample.name, expected, repository().load(PAGE))
        assertFalse(sample.name, journalFile.exists())
        assertEquals(2, schemaVersion())
    }

    @Test
    fun `an old page file is merged into a page of this version`() = forEachSample { sample ->
        // Without the journal, only these ones have all their strokes.
        val isWhole = sample.journal.isEmpty() || sample.name == "interrupted-compaction"
        if (!isWhole) return@forEachSample
        val copy = readPageFile(pageFile.readBytes(), PAGE.id)
        assertEquals(sample.name, PageStrokes(sample.strokes), copy)
        directory.deleteRecursively()
        repository().saveNewPage(PAGE, listOf(added), listOf(image(0)))

        repository().merge(PAGE, copy)

        val strokes = (sample.strokes + added).sortedWith(Stroke.DRAWING_ORDER)
        val expected = PageStrokes(strokes, images = listOf(image(0)))
        assertEquals(sample.name, expected, repository().load(PAGE))
    }

    @Test
    fun `every stroke survives the next compaction`() = forEachSample { sample ->
        repository().compact(PAGE)
        runCurrent()

        assertFalse(sample.name, journalFile.exists())
        assertEquals(sample.name, PageStrokes(sample.strokes), repository().load(PAGE))
    }

    @Test
    fun `every stroke survives a new edit, then a compaction`() = forEachSample { sample ->
        val expected = PageStrokes((sample.strokes + added).sortedWith(Stroke.DRAWING_ORDER))
        val repository = repository()

        repository.save(PAGE, StrokeEdit(added = listOf(added)))
        runCurrent()
        assertEquals(sample.name, expected, repository().load(PAGE))

        repository.compact(PAGE)
        runCurrent()
        assertFalse(sample.name, journalFile.exists())
        assertEquals(sample.name, expected, repository().load(PAGE))
    }

    @Test
    fun `a crash at any step of the first compaction loses nothing`() = forEachSample { sample ->
        // Write the version 2 page file, rename it, delete the version 1 journal.
        val oldFiles = directory.listFiles()!!.associateWith { it.readBytes() }
        for (crashAt in 0..2) {
            for (writtenPart in listOf(0.0, 0.5, 1.0)) {
                directory.listFiles()!!.forEach { it.delete() }
                oldFiles.forEach { (file, bytes) -> file.writeBytes(bytes) }
                val files = FailingFileLayer { if (it >= crashAt) writtenPart else null }

                repository(files).compact(PAGE)
                runCurrent()

                val step = "${sample.name}, crash at $crashAt"
                if (crashAt == 2 && sample.journal.isNotEmpty()) {
                    // The state between the two versions: both files, one of each.
                    assertEquals(step, 2, schemaVersion())
                    assertArrayEquals(step, oldFiles[journalFile], journalFile.readBytes())
                }
                assertEquals(step, PageStrokes(sample.strokes), repository().load(PAGE))

                val restarted = repository()
                restarted.save(PAGE, StrokeEdit(added = listOf(added), images = listOf(image(0))))
                restarted.compact(PAGE)
                runCurrent()
                assertFalse(step, journalFile.exists())
                val strokes = (sample.strokes + added).sortedWith(Stroke.DRAWING_ORDER)
                val expected = PageStrokes(strokes, images = listOf(image(0)))
                assertEquals(step, expected, repository().load(PAGE))
            }
        }
    }

    @Test
    fun `an old journal damaged in the middle keeps its first edits and a copy`() = runTest {
        val damaged = checkNotNull(resource("journal-only.journal"))
        // The first record adds the first stroke. The second one gets a wrong byte.
        val firstLength = 8 + ByteBuffer.wrap(damaged).getInt()
        damaged[firstLength + 20]++
        directory.mkdirs()
        journalFile.writeBytes(damaged)
        val first = VERSION_1_SAMPLES.single { it.name == "journal-only" }.journal.first().added

        assertEquals(PageStrokes(first), repository().load(PAGE))
        assertArrayEquals(damaged, journalFile.readBytes())
        val repository = repository()
        repository.save(PAGE, StrokeEdit(added = listOf(added)))
        repository.compact(PAGE)
        runCurrent()

        val expected = (first + added).sortedWith(Stroke.DRAWING_ORDER)
        assertEquals(PageStrokes(expected), repository().load(PAGE))
        assertArrayEquals(damaged, File("${journalFile.path}.corrupt").readBytes())
    }

    private val added = stroke(50)

    private fun schemaVersion(): Int {
        val payload = pageFile.readBytes().let { it.copyOf(it.size - 4) }
        return PageFile.ADAPTER.decode(payload).schema_version
    }

    private fun forEachSample(block: suspend TestScope.(Version1Sample) -> Unit) = runTest {
        for (sample in VERSION_1_SAMPLES) {
            directory.deleteRecursively()
            directory.mkdirs()
            resource("${sample.name}.pb")?.let { pageFile.writeBytes(it) }
            resource("${sample.name}.journal")?.let { journalFile.writeBytes(it) }
            assertEquals(sample.name, sample.compacted.isNotEmpty(), pageFile.exists())
            assertEquals(sample.name, sample.journal.isNotEmpty(), journalFile.exists())
            block(sample)
        }
    }

    private fun resource(name: String): ByteArray? =
        javaClass.getResourceAsStream("/page-v1/$name")?.use { it.readBytes() }

    private fun TestScope.repository(files: FileLayer = DiskFileLayer) =
        JournalStrokeRepository(
            folder.root,
            StandardTestDispatcher(testScheduler),
            files,
            backgroundScope,
        )
}
