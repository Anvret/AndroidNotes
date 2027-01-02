package com.anvret.androidnotes.data

import com.anvret.androidnotes.data.thumbnails.thumbnailFile
import com.anvret.androidnotes.model.PageTheme
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** There must be one instance for the whole app, so that two purges never overlap. */
class RoomTrashPurge(
    private val dao: TrashDao,
    private val strokeRepository: StrokeRepository,
    private val thumbnailsDirectory: File,
    private val assets: AssetRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) : TrashPurge {
    private val mutex = Mutex()

    override suspend fun emptyTrash() = purge { dao.startPurge(Long.MAX_VALUE, now()) }

    override suspend fun purgeExpired() = purge {
        val now = now()
        dao.startPurge(deletedBefore = now - TRASH_RETENTION.inWholeMilliseconds, now)
    }

    override suspend fun purgeNotebook(id: UUID) = purge { dao.startPurgeOf(id, now()) }

    /** Leaving the trash screen does not stop it. */
    private suspend fun purge(start: suspend () -> Unit) {
        withContext(NonCancellable + dispatcher) {
            // Not behind the purge in progress: a notebook deleted during that wait would go too.
            withIOExceptions { start() }
            mutex.withLock {
                var failure: IOException? = null
                for (id in withIOExceptions { dao.notebooksToPurge() }) {
                    try {
                        deleteNotebook(id)
                    } catch (e: IOException) {
                        if (failure == null) failure = e else failure.addSuppressed(e)
                    }
                }
                // Last: the assets of a purged notebook are only unused once its rows are gone. If
                // the
                // app is killed before, the next purge does it, even with nothing else to delete.
                try {
                    assets.deleteUnused()
                } catch (e: IOException) {
                    if (failure == null) failure = e else failure.addSuppressed(e)
                }
                failure?.let { throw it }
            }
        }
    }

    /** The row goes last: as long as it is there, the purge starts again. */
    private suspend fun deleteNotebook(id: UUID) {
        strokeRepository.deleteNotebook(id)
        for (pageId in withIOExceptions { dao.pageIds(id) }) {
            for (theme in PageTheme.entries) {
                Files.deleteIfExists(thumbnailFile(thumbnailsDirectory, pageId, theme).toPath())
            }
        }
        withIOExceptions { dao.deleteNotebook(id) }
    }
}
