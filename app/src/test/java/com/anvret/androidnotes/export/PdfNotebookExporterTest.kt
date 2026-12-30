package com.anvret.androidnotes.export

import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.FakeSettingsRepository
import com.anvret.androidnotes.data.FakeStrokeRepository
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.export.ExportException.Reason
import com.anvret.androidnotes.ink.testPages
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val HOUR = 3_600_000L

class PdfNotebookExporterTest {
    @get:Rule val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, "export") }
    private val notebooks = FakeNotebookRepository()
    private val strokes = FakeStrokeRepository(notebooks.inkedPages)
    private val settings = FakeSettingsRepository()
    private val documents = mutableListOf<FakeDocument>()
    private var openFile: (File) -> OutputStream = File::outputStream
    private val exporter by lazy {
        PdfNotebookExporter(
            directory,
            notebooks,
            strokes,
            settings,
            ExportNames("Sans titre") { title, number -> "$title - page $number" },
            Dispatchers.Unconfined,
            openFile = openFile,
        ) {
            FakeDocument(it).also { document -> documents += document }
        }
    }
    private lateinit var notebookId: UUID
    private lateinit var pages: List<Page>

    @Before
    fun createNotebook() = runBlocking {
        notebookId =
            notebooks
                .createNotebook(
                    "Maths",
                    PageFormat.A4,
                    PageOrientation.PORTRAIT,
                    PageBackground.LINED,
                )
                .id
        val (first, second, third) = testPages(3, notebookId)
        pages =
            listOf(
                first,
                second.copy(format = PageFormat.A5, orientation = PageOrientation.LANDSCAPE),
                third.copy(format = PageFormat.LETTER),
            )
        notebooks.allPages.value = pages
    }

    @Test
    fun `a notebook gives all its pages in order, with their own format`() = runBlocking {
        strokes.strokes[pages[0].id] = listOf(stroke(1), stroke(2))
        strokes.strokes[pages[2].id] = listOf(stroke(3))

        val steps = exporter.export(notebookId).toList()

        val file = (steps.last() as ExportStep.Done).file
        assertEquals(
            listOf(0, 1, 2, 3).map { ExportStep.Drawing(it, 3) } +
                listOf(ExportStep.Writing, ExportStep.Done(file)),
            steps,
        )
        val document = documents.single()
        // The second page is empty: it is there too.
        assertEquals(
            listOf(
                pages[0] to listOf(stroke(1), stroke(2)),
                pages[1] to emptyList(),
                pages[2] to listOf(stroke(3)),
            ),
            document.pages,
        )
        assertTrue(document.isClosed)
        assertEquals("Maths.pdf", file.name)
        assertEquals(FakeDocument.CONTENT, file.readText())
    }

    @Test
    fun `a single page is exported alone, under its number`() = runBlocking {
        val file = export(pages[1].id)

        assertEquals(listOf(pages[1]), documents.single().pages.map { it.first })
        assertEquals("Maths - page 2.pdf", file.name)
    }

    @Test
    fun `the chosen stroke style is used for a notebook and for a page`() = runBlocking {
        settings.saved.value = AppSettings(pdfStrokeStyle = PdfStrokeStyle.LINE)
        export()
        export(pages[1].id)
        settings.saved.value = AppSettings()
        export()

        assertEquals(
            listOf(PdfStrokeStyle.LINE, PdfStrokeStyle.LINE, PdfStrokeStyle.OUTLINE),
            documents.map { it.strokeStyle },
        )
    }

    @Test
    fun `settings that cannot be read give the exact outline`() = runBlocking {
        settings.saved.value = AppSettings(pdfStrokeStyle = PdfStrokeStyle.LINE)
        settings.failure = IOException("unreadable")

        export()

        assertEquals(PdfStrokeStyle.OUTLINE, documents.single().strokeStyle)
    }

    @Test
    fun `nothing is exported when a page cannot be read completely`() = runBlocking {
        strokes.readOnlyPages[pages[1].id] = ReadOnlyReason.UNREADABLE

        val failure = failureOf(null) as ExportException

        assertEquals(Reason.PAGE_READ_ONLY to 2, failure.reason to failure.pageNumber)
        assertNothingLeft()
        // The other pages can still be exported alone.
        assertTrue(export(pages[0].id).exists())
    }

    @Test
    fun `a missing notebook or page is refused`() = runBlocking {
        notebooks.deletePage(pages[1].id)
        assertEquals(Reason.MISSING, (failureOf(pages[1].id) as ExportException).reason)

        notebooks.allPages.value = emptyList()
        assertEquals("no page", Reason.MISSING, (failureOf(null) as ExportException).reason)

        notebooks.allPages.value = pages
        notebooks.deleteNotebook(notebookId)
        assertEquals("in the trash", Reason.MISSING, (failureOf(null) as ExportException).reason)
    }

    @Test
    fun `a page deleted meanwhile is still exported, as when the export started`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        strokes.loadGate = gate
        val job = launch { exporter.export(notebookId).collect() }
        yield()

        notebooks.deletePage(pages[2].id)
        gate.complete(Unit)
        job.join()

        assertEquals(pages, documents.single().pages.map { it.first })
    }

    @Test
    fun `a full disk is an error and leaves no truncated file`() = runBlocking {
        openFile = { FullDiskStream(it.outputStream(), roomFor = 5) }

        assertEquals("No space left on device", failureOf(null)?.message)
        assertNothingLeft()
    }

    @Test
    fun `a cancelled export stops at the next page and leaves nothing`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        strokes.loadGate = gate
        val job = launch { exporter.export(notebookId).collect() }
        yield()
        assertEquals(listOf(pages[0].id), strokes.loadedPages)

        job.cancel()
        gate.complete(Unit)
        job.join()

        assertEquals(listOf(pages[0].id), strokes.loadedPages)
        assertNothingLeft()
    }

    @Test
    fun `an export cancelled while its file is written leaves nothing`() = runBlocking {
        val job =
            launch(start = CoroutineStart.LAZY) {
                exporter.export(notebookId).collect()
            }
        openFile = { file ->
            job.cancel()
            file.outputStream()
        }
        job.start()
        job.join()

        assertEquals(1, documents.size)
        assertNothingLeft()
    }

    @Test
    fun `two exports of a notebook are two files`() = runBlocking {
        val first = export()
        assertNotEquals(first, export())
        assertTrue("may still be read by another app", first.exists())
    }

    @Test
    fun `the files of the day before are deleted, the recent ones stay`() = runBlocking {
        val old = export()
        val recent = export()
        old.parentFile!!.setLastModified(System.currentTimeMillis() - 25 * HOUR)
        recent.parentFile!!.setLastModified(System.currentTimeMillis() - 23 * HOUR)

        export()

        assertFalse(old.parentFile!!.exists())
        assertTrue(recent.exists())
    }

    private suspend fun export(pageId: UUID? = null): File =
        (exporter.export(notebookId, pageId).first { it is ExportStep.Done } as ExportStep.Done)
            .file

    private suspend fun failureOf(pageId: UUID?): IOException? =
        try {
            exporter.export(notebookId, pageId).collect()
            null
        } catch (e: IOException) {
            e
        }

    private fun assertNothingLeft() {
        assertEquals(emptyList<File>(), directory.listFiles().orEmpty().toList())
        assertTrue(documents.all { it.isClosed })
    }

    /** Like Android's: it writes in several times, and catches the exceptions of the stream. */
    private class FakeDocument(val strokeStyle: PdfStrokeStyle) : ExportDocument {
        val pages = mutableListOf<Pair<Page, List<Stroke>>>()
        var isClosed = false

        override fun addPage(page: Page, strokes: List<Stroke>) {
            pages += page to strokes
        }

        override fun writeTo(output: OutputStream) {
            for (part in CONTENT.chunked(4)) {
                try {
                    output.write(part.toByteArray())
                } catch (_: IOException) {}
            }
        }

        override fun close() {
            isClosed = true
        }

        companion object {
            const val CONTENT = "the whole document"
        }
    }

    private class FullDiskStream(private val output: OutputStream, private var roomFor: Int) :
        OutputStream() {
        override fun write(byte: Int) {
            if (roomFor-- <= 0) throw IOException("No space left on device")
            output.write(byte)
        }

        override fun close() = output.close()
    }
}
