package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/** Keeps everything in memory, for the ViewModel tests. */
class FakeNotebookRepository : NotebookRepository {
    /** While set, every write and every new read fails with it. */
    var failure: IOException? = null

    /** The notebooks, those in the trash included. */
    val allNotebooks = MutableStateFlow(emptyList<Notebook>())
    val allPages = MutableStateFlow(emptyList<Page>())

    private val deviceId = UUID.randomUUID()
    private var clock = 0L

    override val notebooks: Flow<List<Notebook>> =
        allNotebooks
            .map { all ->
                all.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt }
            }
            .onStart { failIfAsked() }

    override val trashedNotebooks: Flow<List<Notebook>> =
        allNotebooks
            .map { all ->
                all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
            }
            .onStart { failIfAsked() }

    override fun pages(notebookId: UUID): Flow<List<Page>> =
        allPages
            .map { all ->
                all.filter { it.notebookId == notebookId && it.deletedAt == null }
                    .sortedBy { it.orderKey }
            }
            .onStart { failIfAsked() }

    override suspend fun createNotebook(
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
    ): Notebook {
        failIfAsked()
        val now = ++clock
        val notebook =
            Notebook(
                id = UUID.randomUUID(),
                title = title,
                defaultFormat = defaultFormat,
                defaultOrientation = defaultOrientation,
                defaultBackground = defaultBackground,
                createdAt = now,
                updatedAt = now,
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
                createdAt = now,
                updatedAt = now,
                deletedAt = null,
                deviceId = deviceId,
            )
        allPages.update { it + firstPage }
        allNotebooks.update { it + notebook }
        return notebook
    }

    override suspend fun renameNotebook(id: UUID, title: String) =
        change(id) { if (it.deletedAt == null) it.copy(title = title) else it }

    override suspend fun deleteNotebook(id: UUID) =
        change(id) { if (it.deletedAt == null) it.copy(deletedAt = clock) else it }

    override suspend fun restoreNotebook(id: UUID) = change(id) { it.copy(deletedAt = null) }

    private fun change(id: UUID, transform: (Notebook) -> Notebook) {
        failIfAsked()
        val now = ++clock
        allNotebooks.update { all ->
            all.map { old ->
                val new = if (old.id == id) transform(old) else old
                if (new == old) old else new.copy(updatedAt = now)
            }
        }
    }

    private fun failIfAsked() {
        failure?.let { throw it }
    }
}
