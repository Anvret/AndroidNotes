package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupProgress
import com.anvret.androidnotes.data.BackupReport
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.NotebookDao
import com.anvret.androidnotes.data.NotebookEntity
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageEntity
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.StoredPage
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.encodePageFile
import com.anvret.androidnotes.data.toModel
import com.anvret.androidnotes.data.withIOExceptions
import com.anvret.androidnotes.model.AssetHash
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** `deletedAt` of a notebook whose purge has started, see `TrashDao`. Its files go away. */
private const val PURGE_STARTED = 0L

/** The app that keeps a folder can still be writing a file that was just closed. */
private const val CHECK_ATTEMPTS = 3
private val CHECK_DELAY = 2.seconds

/**
 * Makes backups, while the user goes on. Each page is read at once with its row, and after every
 * edit already given to [strokes]: the backup has it as it was at one moment, which is not the same
 * for all the pages.
 *
 * @param main the thread of [openNotebooks]
 */
internal class BackupCreator(
    private val dao: NotebookDao,
    private val repository: RoomNotebookRepository,
    private val strokes: StrokeRepository,
    private val assets: AssetRepository,
    private val openNotebooks: OpenNotebooks,
    /** Written in the header of each backup. */
    val deviceId: suspend () -> UUID,
    private val main: CoroutineDispatcher = Dispatchers.Main,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** @property createdAt epoch milliseconds */
    class Created(val report: BackupReport, val createdAt: Long)

    /**
     * Writes a backup in [folder] under a temporary name, reads it back entirely, then gives it its
     * name. If that fails or is cancelled, the temporary file is deleted and the other files of the
     * folder are as they were. If the app is killed, the temporary file stays until a backup made
     * at least a day later.
     *
     * @throws IOException see [toBackupError]
     */
    suspend fun create(
        folder: BackupFolder,
        isAutomatic: Boolean,
        onProgress: (BackupProgress) -> Unit,
    ): Created =
        withContext(dispatcher) {
            onProgress(BackupProgress())
            val header = Header(now(), isAutomatic, deviceId())
            val name = BackupNames.backup(header.createdAt, isAutomatic)
            val temporary = folder.create(BackupNames.temporary(name))
            var published: BackupDocument? = null
            try {
                val written = write(temporary, header, onProgress)
                check(temporary, written.expected, onProgress)
                published = publish(folder, temporary, name, written.expected, onProgress)
                deleteAbandoned(folder)
                val report =
                    BackupReport(
                        published.name,
                        written.expected.manifest.notebooks.size,
                        written.notes,
                    )
                Created(report, header.createdAt)
            } finally {
                if (published == null) {
                    withContext(NonCancellable) { deleteQuietly(temporary) }
                }
            }
        }

    /**
     * A text that changes when a notebook, a page or its ink does. It only looks at the dates, so
     * it can also change after a mere compaction.
     */
    suspend fun currentState(): String =
        withContext(dispatcher) {
            val state = StringBuilder()
            for (notebook in savedNotebooks()) {
                state.append(notebook).append('\n')
                for (page in withIOExceptions { dao.allPages(notebook.id) }) {
                    currentCoroutineContext().ensureActive()
                    val ink = strokes.inkVersions(page.toModel()).first()
                    state.append(page).append(ink).append('\n')
                }
            }
            sha256Of(state.toString().toByteArray())
        }

    private suspend fun savedNotebooks(): List<NotebookEntity> = withIOExceptions {
        dao.allNotebooks().filter { it.deletedAt != PURGE_STARTED }
    }

    private class Written(val expected: CheckedBackup, val notes: List<BackupNote>)

    private suspend fun write(
        document: BackupDocument,
        header: Header,
        onProgress: (BackupProgress) -> Unit,
    ): Written {
        val context = currentCoroutineContext()
        document.openOutput().use { output ->
            val writer = BackupWriter(output, header) { context.ensureActive() }
            val pages = writePages(writer, onProgress)
            if (pages.isEmpty()) throw BackupException(BackupError.NOTHING_TO_SAVE)
            val lost = writeAssets(writer, pages, onProgress)
            val expected = writer.finish(pages.map { it.saved })
            return Written(expected, notes(pages, lost))
        }
    }

    /** A notebook whose pages are written. */
    private class WrittenNotebook(
        val saved: SavedNotebook,
        /** Their files are saved as they are. */
        val damagedPages: Int,
        /** A file of them at least could not be saved. */
        val lostPages: Int,
        val assets: Set<AssetHash>,
    )

    private suspend fun writePages(
        writer: BackupWriter,
        onProgress: (BackupProgress) -> Unit,
    ): List<WrittenNotebook> {
        val total = savedNotebooks().sumOf { withIOExceptions { dao.allPages(it.id) }.size }
        var done = 0L
        fun onPage() = onProgress(BackupProgress(BackupStep.WRITING_PAGES, done++, total.toLong()))
        onPage()
        // Again after each one: the user can create others meanwhile.
        val seen = HashSet<UUID>()
        val written = ArrayList<WrittenNotebook>()
        while (true) {
            val notebook = savedNotebooks().firstOrNull { seen.add(it.id) } ?: return written
            writeNotebook(writer, notebook.id, ::onPage)?.let { written += it }
        }
    }

    /** Returns null if the notebook is deleted for good meanwhile. */
    private suspend fun writeNotebook(
        writer: BackupWriter,
        notebookId: UUID,
        onPage: () -> Unit,
    ): WrittenNotebook? {
        // The strokes of a notebook that was just left.
        withContext(main) { openNotebooks.awaitCleanup(notebookId) }
        val pages = LinkedHashMap<UUID, SavedPage>()
        val used = LinkedHashSet<AssetHash>()
        var damagedPages = 0
        var lostPages = 0
        while (true) {
            val left = withIOExceptions { dao.allPages(notebookId) }.filter { it.id !in pages }
            if (left.isEmpty()) break
            for (row in left) {
                currentCoroutineContext().ensureActive()
                val read = readPage(row) ?: return null
                val content = read.stored.content
                val page = read.row.toModel()
                val isUnreadable = content.readOnly != null
                if (
                    !isUnreadable && (content.strokes.isNotEmpty() || content.images.isNotEmpty())
                ) {
                    val ink = PageContent(content.strokes, content.images)
                    writer.writePage(page.id, encodePageFile(page.id, ink))
                }
                for (file in read.stored.damagedFiles) {
                    writer.writeDamagedPage(page.id, file.kind, file.bytes)
                }
                if (read.stored.hasLostFiles) lostPages++
                else if (isUnreadable || read.stored.damagedFiles.isNotEmpty()) damagedPages++
                val pageAssets = LinkedHashSet(read.assets)
                content.images.mapTo(pageAssets) { it.assetHash }
                page.source?.let { pageAssets += it.hash }
                pages[page.id] = SavedPage(page, isUnreadable, pageAssets)
                used += pageAssets
                onPage()
            }
        }
        val notebook = liveRow(notebookId)?.toModel() ?: return null
        val inOrder =
            pages.values.sortedWith(compareBy({ it.page.orderKey }, { it.page.id.toString() }))
        return WrittenNotebook(SavedNotebook(notebook, inOrder), damagedPages, lostPages, used)
    }

    private class ReadPage(
        val row: PageEntity,
        val stored: StoredPage,
        val assets: List<AssetHash>,
    )

    /**
     * No page action and no merge runs meanwhile, so the ink and the row go together. Returns null
     * if the purge of the notebook has started: it may have deleted the ink before it was read.
     */
    private suspend fun readPage(page: PageEntity): ReadPage? = repository.pageAction {
        val row = dao.page(page.id) ?: return@pageAction null
        val stored = strokes.loadForBackup(row.toModel())
        val hashes = dao.assetsOf(page.id).map { AssetHash(it) }
        // After the ink: the purge says that it starts before it deletes anything.
        if (liveRow(page.notebookId) == null) null else ReadPage(row, stored, hashes)
    }

    private suspend fun liveRow(notebookId: UUID): NotebookEntity? = withIOExceptions {
        dao.notebook(notebookId)?.takeIf { it.deletedAt != PURGE_STARTED }
    }

    /** Returns those that are missing or damaged. */
    private suspend fun writeAssets(
        writer: BackupWriter,
        notebooks: List<WrittenNotebook>,
        onProgress: (BackupProgress) -> Unit,
    ): Set<AssetHash> {
        val hashes = notebooks.flatMapTo(LinkedHashSet()) { it.assets }
        val lost = HashSet<AssetHash>()
        hashes.forEachIndexed { index, hash ->
            onProgress(
                BackupProgress(BackupStep.WRITING_ASSETS, index.toLong(), hashes.size.toLong()),
            )
            val file = assets.find(hash)
            if (file == null || !writer.writeAsset(hash, file)) lost += hash
        }
        return lost
    }

    private suspend fun notes(
        notebooks: List<WrittenNotebook>,
        lost: Set<AssetHash>,
    ): List<BackupNote> = buildList {
        for (notebook in notebooks) {
            val title = notebook.saved.notebook.title
            if (notebook.lostPages > 0) {
                add(BackupNote(BackupNoteKind.NOT_SAVED, title, notebook.lostPages))
            }
            if (notebook.damagedPages > 0) {
                add(BackupNote(BackupNoteKind.SAVED_AS_DAMAGED, title, notebook.damagedPages))
            }
            val lostHere = notebook.assets.count { it in lost }
            // Not if the user has just deleted the notebook for good, and its files with it.
            if (lostHere > 0 && liveRow(notebook.saved.notebook.id) != null) {
                add(BackupNote(BackupNoteKind.MISSING_ASSETS, title, lostHere))
            }
        }
    }

    /** @throws BackupException if [document] is not exactly what was written */
    private suspend fun check(
        document: BackupDocument,
        expected: CheckedBackup,
        onProgress: (BackupProgress) -> Unit,
    ) {
        val context = currentCoroutineContext()
        val total = document.size() ?: 0
        var attempt = 1
        while (true) {
            val failure =
                try {
                    val found =
                        checkBackup(document::openInput) { count ->
                            context.ensureActive()
                            onProgress(BackupProgress(BackupStep.CHECKING, count, total))
                        }
                    val isSame =
                        found.sha256 == expected.sha256 && found.manifest == expected.manifest
                    if (isSame) return
                    null
                } catch (e: BackupException) {
                    e
                }
            if (attempt++ == CHECK_ATTEMPTS) {
                throw BackupException(BackupError.CHECK_FAILED, failure)
            }
            delay(CHECK_DELAY)
        }
    }

    /** Gives its name to a checked backup, never in place of another file. */
    private suspend fun publish(
        folder: BackupFolder,
        temporary: BackupDocument,
        name: String,
        expected: CheckedBackup,
        onProgress: (BackupProgress) -> Unit,
    ): BackupDocument {
        val size = temporary.size()
        val free = BackupNames.free(name, folder.list().mapTo(HashSet()) { it.name })
        val renamed =
            try {
                temporary.rename(free)
            } catch (_: IOException) {
                null
            }
        val isNamed = renamed != null && !BackupNames.isTemporary(renamed.name)
        if (isNamed && renamed.size() == size) return renamed
        // This folder cannot rename. The checked file goes away only once its copy is checked too.
        val source = renamed ?: temporary
        val copy = folder.create(free)
        var isChecked = false
        try {
            val context = currentCoroutineContext()
            source.openInput().use { input ->
                copy.openOutput().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        context.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(copy, expected, onProgress)
            isChecked = true
        } finally {
            withContext(NonCancellable) { deleteQuietly(if (isChecked) source else copy) }
            // Else the caller deletes the temporary file.
            if (!isChecked && renamed != null) deleteQuietly(renamed)
        }
        return copy
    }

    /** Only once there is a new backup. */
    private fun deleteAbandoned(folder: BackupFolder) {
        try {
            folder
                .list()
                .filter { BackupNames.isAbandoned(it.name, now()) }
                .forEach(::deleteQuietly)
        } catch (_: IOException) {
            // The next backup does it.
        }
    }

    private fun deleteQuietly(document: BackupDocument) {
        try {
            document.delete()
        } catch (_: IOException) {}
    }
}
