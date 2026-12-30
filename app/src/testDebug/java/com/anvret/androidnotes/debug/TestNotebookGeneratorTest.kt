package com.anvret.androidnotes.debug

import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.model.Page
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val PAGE_COUNT = 4

class TestNotebookGeneratorTest {
    @get:Rule val folder = TemporaryFolder()

    private val notebooks = FakeNotebookRepository()

    @Test
    fun `every page is read back from its own file`() = runBlocking {
        val progress = mutableListOf<Int>()

        generator().generate { progress += it }

        val notebook = notebooks.notebooks.first().single()
        assertEquals("Test", notebook.title)
        assertEquals((1..PAGE_COUNT).toList(), progress)
        val pages = notebooks.pages(notebook.id).first()
        assertEquals(PAGE_COUNT, pages.size)
        val reader = JournalStrokeRepository(folder.root)
        pages.forEachIndexed { index, page ->
            val dense = DensePage(index)
            assertEquals(dense.format, page.format)
            assertEquals(dense.orientation, page.orientation)
            assertEquals(dense.background, page.background)
            val content = reader.load(page)
            assertNull(content.readOnly)
            assertEquals(dense.strokeCount, content.strokes.size)
            assertTrue(content.strokes.all { it.deviceId == page.deviceId })
        }
        assertEquals(pages.map { "${it.id}.pb" }.toSet(), files(notebook.id))
    }

    @Test
    fun `a second notebook shares nothing with the first`() = runBlocking {
        repeat(2) { generator().generate() }

        val pages = notebooks.allPages.value
        assertEquals(2, notebooks.notebooks.first().size)
        val reader = JournalStrokeRepository(folder.root)
        val ids = pages.flatMap { page: Page -> reader.load(page).strokes.map { it.id } }
        assertEquals(2 * (0 until PAGE_COUNT).sumOf { DensePage(it).strokeCount }, ids.size)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `a cancelled notebook goes to the trash`() = runBlocking {
        lateinit var cancel: () -> Unit
        val progress = mutableListOf<Int>()
        val job = launch {
            generator().generate {
                progress += it
                if (it == 2) cancel()
            }
        }
        cancel = { job.cancel() }
        job.join()

        assertEquals(listOf(1, 2), progress)
        assertTrue(notebooks.notebooks.first().isEmpty())
        assertEquals("Unfinished", notebooks.trashedNotebooks.first().single().title)
    }

    @Test
    fun `a full disk stops it, and the notebook goes to the trash`() = runBlocking {
        // Each page is a write, then a rename: this is the second page.
        val fullDisk = FailingFileLayer { if (it >= 2) 0.5 else null }

        assertThrows(IOException::class.java) {
            runBlocking { generator(fullDisk).generate() }
        }

        assertTrue(notebooks.notebooks.first().isEmpty())
        assertNotNull(notebooks.trashedNotebooks.first().single().deletedAt)
    }

    @Test
    fun `leaving before the start makes nothing`() = runBlocking {
        val job = launch { generator().generate() }
        job.cancelAndJoin()

        assertTrue(notebooks.allNotebooks.value.isEmpty())
    }

    private fun generator(files: FailingFileLayer = FailingFileLayer()) =
        TestNotebookGenerator(
            notebooks,
            JournalStrokeRepository(folder.root, files = files),
            title = "Test",
            incompleteTitle = "Unfinished",
            pageCount = PAGE_COUNT,
        )

    private fun files(notebookId: UUID): Set<String> =
        File(folder.root, notebookId.toString()).list().orEmpty().toSet()
}
