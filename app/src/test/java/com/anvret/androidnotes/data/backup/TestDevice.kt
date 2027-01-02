package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.AssetDao
import com.anvret.androidnotes.data.BackupProgress
import com.anvret.androidnotes.data.DeviceIdStore
import com.anvret.androidnotes.data.FakeNotebookDao
import com.anvret.androidnotes.data.MemoryPreferences
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.RestoreReport
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.RoomTrashPurge
import com.anvret.androidnotes.data.StoredPage
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.TrashDao
import com.anvret.androidnotes.data.assets.FileAssetRepository
import com.anvret.androidnotes.data.merge.RoomNotebookMerger
import com.anvret.androidnotes.data.strokes.DEVICE_ID
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.toEntity
import com.anvret.androidnotes.data.toModel
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** What a notebook has: its row, and its pages by ID. */
internal data class NotebookContent(
    val notebook: Notebook,
    val pages: Map<UUID, Pair<Page, PageStrokes>>,
)

/** What stays when the app is killed, in [root], and the [app]. The page files are real. */
internal class TestDevice(private val test: TestScope, private val root: File) {
    val dao = FakeNotebookDao()
    val files = FailingFileLayer { stepFails() }
    val notebooksDirectory = File(root, "notebooks")
    private val assetsDirectory = File(root, "assets")

    /** Every write, to a file or to the database, is a step. From [failFrom] on, all fail. */
    var steps = 0
        private set

    var failFrom = Int.MAX_VALUE
    var failure = "killed"

    var now = 1_000_000L

    /** Written in the backups. */
    var deviceId: UUID = DEVICE_ID

    /** During a backup: a page was read. */
    var afterRead: suspend (Page) -> Unit = {}

    init {
        dao.beforeWriteNotebook = ::step
        dao.beforeInsertPage = { step() }
        dao.beforeUpdatePage = ::step
    }

    var app = App()
        private set

    fun restart() {
        failFrom = Int.MAX_VALUE
        app = App()
    }

    private fun stepFails(): Double? = if (steps++ >= failFrom) 0.5 else null

    private fun step() {
        if (stepFails() != null) throw IOException(failure)
    }

    inner class App {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val strokes =
            JournalStrokeRepository(notebooksDirectory, dispatcher, files, test.backgroundScope)
        val repository = RoomNotebookRepository(dao, DeviceIdStore(MemoryPreferences()), strokes)
        val assets =
            FileAssetRepository(
                assetsDirectory,
                notebooksDirectory,
                PageAssetDao(),
                dispatcher,
                files,
            )
        val openNotebooks = OpenNotebooks(repository, test.backgroundScope)
        private val readStrokes =
            object : StrokeRepository by strokes {
                override suspend fun loadForBackup(page: Page): StoredPage =
                    strokes.loadForBackup(page).also { afterRead(page) }
            }
        val purge =
            RoomTrashPurge(
                PurgeDao(),
                strokes,
                File(root, "thumbnails"),
                assets,
                dispatcher,
                now = { now },
            )
        private val merger =
            RoomNotebookMerger(
                dao,
                repository,
                strokes,
                assets,
                purge,
                openNotebooks,
                main = dispatcher,
                dispatcher = dispatcher,
            )
        val creator =
            BackupCreator(
                dao,
                repository,
                readStrokes,
                assets,
                openNotebooks,
                { deviceId },
                main = dispatcher,
                dispatcher = dispatcher,
                now = { now },
            )
        val restorer = BackupRestorer(dao, assets, merger, dispatcher, now = { now })
    }

    suspend fun put(vararg notebooks: NotebookContent) {
        for (content in notebooks) {
            dao.notebooks[content.notebook.id] = content.notebook.toEntity()
            for ((page, ink) in content.pages.values) {
                dao.pages.value += page.id to page.toEntity()
                if (ink.strokes.isNotEmpty() || ink.images.isNotEmpty()) {
                    app.strokes.saveNewPage(page, ink.strokes, ink.images)
                }
            }
        }
    }

    /** All that the user has, by notebook ID. */
    suspend fun content(): Map<UUID, NotebookContent> =
        dao.allNotebooks().associate { row ->
            val pages = dao.allPages(row.id).map { it.toModel() }
            row.id to
                NotebookContent(
                    row.toModel(),
                    pages.associate { it.id to (it to app.strokes.load(it)) },
                )
        }

    suspend fun addAsset(text: String, vararg pages: Page): AssetHash =
        app.assets.import({ text.byteInputStream() }) { hash ->
            pages.forEach { app.assets.addToPage(it.id, hash) }
            hash
        }

    fun assetFile(hash: AssetHash) = File(assetsDirectory, hash.value)

    fun pageFile(page: Page) = File(notebooksDirectory, "${page.notebookId}/${page.id}.pb")

    /** Returns the file. */
    suspend fun backUp(folder: MemoryFolder = MemoryFolder()): ByteArray =
        folder.files.getValue(app.creator.create(folder, isAutomatic = false) {}.report.fileName)

    suspend fun restore(
        file: ByteArray,
        onProgress: (BackupProgress) -> Unit = {},
    ): RestoreReport =
        app.restorer.restore(
            { file.inputStream() },
            file.size.toLong(),
            onChecked = { step() },
            onProgress,
        )

    private inner class PageAssetDao : AssetDao {
        override suspend fun insert(pageAsset: PageAssetEntity) {
            step()
            dao.assets += pageAsset
        }

        override suspend fun isUsed(hash: String) =
            dao.assets.any { it.hash == hash } ||
                dao.pages.value.values.any { it.sourceHash == hash }

        override suspend fun notebookIds() = dao.notebooks.keys.toList()
    }

    private inner class PurgeDao : TrashDao {
        override suspend fun startPurge(deletedBefore: Long, now: Long) {
            for ((id, row) in dao.notebooks.toMap()) {
                val deletedAt = row.deletedAt ?: continue
                if (deletedAt in 1..<deletedBefore) dao.notebooks[id] = row.copy(deletedAt = 0)
            }
        }

        override suspend fun startPurgeOf(id: UUID, now: Long) {
            dao.notebooks.computeIfPresent(id) { _, row -> row.copy(deletedAt = 0) }
        }

        override suspend fun notebooksToPurge() =
            dao.notebooks.values.filter { it.deletedAt == 0L }.map { it.id }

        override suspend fun pageIds(notebookId: UUID) = dao.allPages(notebookId).map { it.id }

        override suspend fun deleteNotebook(id: UUID) {
            dao.notebooks -= id
            val pages = dao.pages.value.values.filter { it.notebookId == id }.map { it.id }
            dao.pages.value -= pages.toSet()
            dao.assets.removeAll { it.pageId in pages }
        }
    }
}
