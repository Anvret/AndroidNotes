package com.anvret.androidnotes.data.thumbnails

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.FakeAssetRepository
import com.anvret.androidnotes.data.ImageFile
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageTheme
import com.anvret.androidnotes.model.PageTheme.DARK
import com.anvret.androidnotes.model.PageTheme.LIGHT
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Creating the repositories again is what a restart of the app does. */
class FileThumbnailRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val notebooks by lazy { File(folder.root, "notebooks") }
    private val directory by lazy { File(folder.root, "cache/thumbnails") }
    private val file by lazy { File(directory, "${PAGE.id}.webp") }
    private val painter = FakePainter()
    private val assets = FakeAssetRepository()

    @Test
    fun `a missing thumbnail is drawn once, then read after a restart`() = runTest {
        assertEquals("BLANK 0", picture())
        assertEquals("BLANK 0", picture())

        assertEquals(1, painter.drawn.get())
        assertEquals(listOf(file.name), directory.list()?.toList())
    }

    @Test
    fun `a thumbnail deleted by the system is drawn again`() = runTest {
        picture()
        directory.deleteRecursively()

        assertEquals("BLANK 0", picture())
        assertEquals(2, painter.drawn.get())
    }

    @Test
    fun `a damaged thumbnail is drawn again`() = runTest {
        picture()
        val good = file.readBytes()
        val damaged =
            mapOf(
                "empty" to ByteArray(0),
                "cut" to good.copyOf(good.size / 2),
                "one byte changed" to good.copyOf().also { it[0]++ },
                "not a thumbnail" to ByteArray(100) { it.toByte() },
                "only zeros" to ByteArray(good.size),
            )
        damaged.entries.forEachIndexed { index, (name, bytes) ->
            file.writeBytes(bytes)

            assertEquals(name, "BLANK 0", picture())
            assertEquals(name, index + 2, painter.drawn.get())
        }
        picture()
        assertEquals(damaged.size + 1, painter.drawn.get())
    }

    @Test
    fun `a thumbnail on screen follows the ink`() = runTest {
        val strokes = strokeRepository()
        val pictures = mutableListOf<String>()
        backgroundScope.launch {
            repository(strokes).thumbnail(PAGE, LIGHT).collect { pictures += it.decodeToString() }
        }
        runCurrent()

        strokes.save(PAGE, add(1))
        runCurrent()
        val deleted = stroke(1).withDeletedAt(2_000, now = 2_000)
        strokes.save(
            PAGE,
            StrokeEdit(listOf(stroke(2), stroke(3)), listOf(DeletionChange(deleted))),
        )
        runCurrent()
        strokes.save(PAGE.copy(id = UUID(1, 1)), add(1))
        runCurrent()

        assertEquals(listOf("BLANK 0", "BLANK 1", "BLANK 2 3"), pictures)
        assertEquals(3, painter.drawn.get())
    }

    @Test
    fun `ink saved just before the app was killed is drawn after a restart`() = runTest {
        picture()

        strokeRepository().save(PAGE, add(1))
        runCurrent()

        assertEquals("BLANK 1", picture())
    }

    @Test
    fun `a new background or format changes the picture, a new place does not`() = runTest {
        picture()
        val moved = PAGE.copy(orderKey = FractionalIndex("a1"), updatedAt = 2_000)
        assertEquals("BLANK 0", picture(moved))
        assertEquals(1, painter.drawn.get())

        val lined = moved.copy(background = PageBackground.LINED, updatedAt = 3_000)
        assertEquals("LINED 0", picture(lined))
        picture(lined.withFormat(lined.format, PageOrientation.LANDSCAPE).copy(updatedAt = 4_000))
        assertEquals(3, painter.drawn.get())
    }

    @Test
    fun `each theme keeps its own picture, and both follow the ink`() = runTest {
        assertEquals("BLANK 0", picture())
        assertEquals("BLANK 0 dark", picture(theme = DARK))
        picture()
        picture(theme = DARK)
        assertEquals("kept when going back and forth", 2, painter.drawn.get())

        strokeRepository().save(PAGE, add(1))
        runCurrent()
        assertEquals("BLANK 1 dark", picture(theme = DARK))
        assertEquals("BLANK 1", picture())
    }

    @Test
    fun `an app that draws pages differently draws them again`() = runTest {
        picture()
        painter.version = "2"
        picture()

        assertEquals(2, painter.drawn.get())
    }

    @Test
    fun `a thumbnail that cannot be stored is still shown`() = runTest {
        // A file where the directory should be.
        File(folder.root, "cache").writeText("")

        assertEquals("BLANK 0", picture())
    }

    @Test
    fun `the thumbnail of a page that cannot be read is not kept`() = runTest {
        val pageFile = File(notebooks, "${PAGE.notebookId}/${PAGE.id}.pb")
        pageFile.parentFile?.mkdirs()
        pageFile.writeBytes(byteArrayOf(1, 2, 3))

        assertEquals("BLANK 0", picture())
        assertFalse(file.exists())
    }

    @Test
    fun `the images are drawn, not the deleted ones`() = runTest {
        assets.files[image(1).assetHash] = File("one")
        strokeRepository().save(PAGE, StrokeEdit(images = listOf(image(1), image(2))))
        runCurrent()
        val deleted = image(2).copy(deletedAt = 5_000, updatedAt = 5_000)
        strokeRepository().save(PAGE, StrokeEdit(images = listOf(deleted)))
        runCurrent()

        assertEquals("BLANK 0 images [one]", picture())
        assertTrue(file.exists())
    }

    @Test
    fun `the thumbnail of a page without all its images is not kept`() = runTest {
        strokeRepository().save(PAGE, StrokeEdit(images = listOf(image(1))))
        runCurrent()
        assertEquals("BLANK 0 images [null]", picture())
        assertFalse(file.exists())

        assets.files[image(1).assetHash] = File("one")
        // This time there is no memory for it.
        painter.canDecode = false
        assertEquals("BLANK 0 images [one]", picture())
        assertFalse(file.exists())
        painter.canDecode = true
        picture()
        assertTrue(file.exists())
    }

    @Test
    fun `thumbnails are drawn one at a time`() = runBlocking {
        val repository =
            FileThumbnailRepository(
                directory,
                JournalStrokeRepository(notebooks),
                assets,
                painter,
                Dispatchers.IO,
            )
        val pages = List(20) { PAGE.copy(id = UUID(1, it.toLong())) }

        // Each page twice, as when two screens show it.
        (pages + pages).map { async { repository.thumbnail(it, LIGHT).first() } }.awaitAll()

        assertEquals(20, painter.drawn.get())
        assertEquals(1, painter.maxActive.get())
    }

    private suspend fun TestScope.picture(page: Page = PAGE, theme: PageTheme = LIGHT): String =
        repository(strokeRepository()).thumbnail(page, theme).first().decodeToString()

    private fun TestScope.repository(strokes: StrokeRepository) =
        FileThumbnailRepository(
            directory,
            strokes,
            assets,
            painter,
            StandardTestDispatcher(testScheduler),
        )

    private fun TestScope.strokeRepository() =
        JournalStrokeRepository(
            notebooks,
            StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
        )

    private fun add(number: Int) = StrokeEdit(added = listOf(stroke(number)))

    /** Its pictures are texts: the background, then the numbers of the strokes, or 0. */
    private class FakePainter : ThumbnailPainter {
        val drawn = AtomicInteger()
        val maxActive = AtomicInteger()
        private val active = AtomicInteger()

        var canDecode = true
        override var version = "1"

        override fun draw(
            page: Page,
            images: List<ImageFile>,
            strokes: List<Stroke>,
            theme: PageTheme,
        ): DrawnThumbnail {
            maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            Thread.sleep(1)
            drawn.incrementAndGet()
            active.decrementAndGet()
            val numbers = strokes.filter { it.deletedAt == null }.map { it.points.x(0) }
            var picture = "${page.background} ${numbers.ifEmpty { listOf(0) }.joinToString(" ")}"
            if (images.isNotEmpty()) picture += " images ${images.map { it.file }}"
            if (theme == DARK) picture += " dark"
            val isComplete = canDecode && images.all { it.file != null }
            return DrawnThumbnail(picture.encodeToByteArray(), isComplete)
        }
    }
}
