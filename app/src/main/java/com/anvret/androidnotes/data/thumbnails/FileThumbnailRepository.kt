package com.anvret.androidnotes.data.thumbnails

import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.ThumbnailRepository
import com.anvret.androidnotes.data.filesOf
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageTheme
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps one picture per page and theme in [directory], which the system can empty at any time. Each
 * file says what it was drawn from, so an outdated one is noticed even after the app was killed.
 */
internal class FileThumbnailRepository(
    private val directory: File,
    private val strokeRepository: StrokeRepository,
    private val assetRepository: AssetRepository,
    private val painter: ThumbnailPainter,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ThumbnailRepository {
    /** Pictures are drawn one at a time, to leave the other cores and the memory to the screen. */
    private val drawing = Mutex()

    override fun thumbnail(page: Page, theme: PageTheme): Flow<ByteArray> =
        strokeRepository
            .inkVersions(page)
            .conflate()
            .map { inkVersion -> thumbnail(page, theme, inkVersion) }
            .flowOn(dispatcher)

    private suspend fun thumbnail(page: Page, theme: PageTheme, inkVersion: String): ByteArray {
        val file = thumbnailFile(directory, page.id, theme)
        // Not Page.updatedAt: moving a page does not change its picture.
        val look = "${page.size} ${page.background} ${page.source}"
        val source = "${painter.version} $look $inkVersion"
        return read(file, source)
            ?: drawing.withLock {
                // Someone else may have drawn it in the meantime.
                read(file, source) ?: draw(page, theme, file, source)
            }
    }

    /** [source] was read before the strokes: ink added since makes the file outdated. */
    private suspend fun draw(
        page: Page,
        theme: PageTheme,
        file: File,
        source: String,
    ): ByteArray {
        val content = strokeRepository.load(page)
        val images = assetRepository.filesOf(content.images)
        val picture = painter.draw(page, images, content.strokes, theme)
        // What could not be read completely may be readable later, with the same page files.
        val isComplete = content.readOnly == null && images.all { it.file != null }
        if (isComplete) write(file, encodeThumbnail(picture, source))
        return picture
    }

    /** Returns null if the file is missing, damaged, or not drawn from [source]. */
    private fun read(file: File, source: String): ByteArray? =
        try {
            decodeThumbnail(file.readBytes(), source)
        } catch (_: IOException) {
            null
        }

    private fun write(file: File, bytes: ByteArray) {
        val temporary = File(file.path + ".tmp")
        try {
            Files.createDirectories(directory.toPath())
            temporary.writeBytes(bytes)
            Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE)
        } catch (_: IOException) {
            // It will be drawn again next time. Gives its room back to a full disk.
            temporary.delete()
        }
    }
}
