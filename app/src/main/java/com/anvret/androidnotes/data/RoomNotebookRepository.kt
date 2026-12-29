package com.anvret.androidnotes.data

import android.database.SQLException
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class RoomNotebookRepository(
    private val dao: NotebookDao,
    private val deviceIdStore: DeviceIdStore,
    private val now: () -> Long = System::currentTimeMillis,
) : NotebookRepository {
    override val notebooks: Flow<List<Notebook>> =
        dao.notebooks().map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override val trashedNotebooks: Flow<List<Notebook>> =
        dao.trashedNotebooks().map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override fun pages(notebookId: UUID): Flow<List<Page>> =
        dao.pages(notebookId).map { rows -> rows.map { it.toModel() } }.withIOExceptions()

    override suspend fun createNotebook(
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
    ): Notebook {
        val createdAt = now()
        val deviceId = deviceIdStore.get()
        val notebook =
            Notebook(
                id = UUID.randomUUID(),
                title = title,
                defaultFormat = defaultFormat,
                defaultOrientation = defaultOrientation,
                defaultBackground = defaultBackground,
                createdAt = createdAt,
                updatedAt = createdAt,
                deletedAt = null,
                deviceId = deviceId,
            )
        val firstPage =
            Page(
                id = UUID.randomUUID(),
                notebookId = notebook.id,
                orderKey = FractionalIndex.between(null, null),
                format = defaultFormat,
                orientation = defaultOrientation,
                background = defaultBackground,
                createdAt = createdAt,
                updatedAt = createdAt,
                deletedAt = null,
                deviceId = deviceId,
            )
        withIOExceptions { dao.insert(notebook.toEntity(), firstPage.toEntity()) }
        return notebook
    }

    override suspend fun renameNotebook(id: UUID, title: String) = withIOExceptions {
        dao.rename(id, title, now())
    }

    override suspend fun deleteNotebook(id: UUID) = withIOExceptions { dao.delete(id, now()) }

    override suspend fun restoreNotebook(id: UUID) = withIOExceptions { dao.restore(id, now()) }
}

/** SQLite reports a full or broken disk with its own unchecked exceptions. */
internal inline fun <T> withIOExceptions(block: () -> T): T =
    try {
        block()
    } catch (e: SQLException) {
        throw IOException("Database access failed", e)
    }

private fun <T> Flow<T>.withIOExceptions(): Flow<T> = catch { withIOExceptions { throw it } }
