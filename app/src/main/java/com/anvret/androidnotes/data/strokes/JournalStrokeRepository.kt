package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.DamagedFile
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StoredPage
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val RETRY_DELAY = 1.seconds

/**
 * Saves strokes in one journal per page (ADR 0002). There must be one instance per
 * [notebooksDirectory], living as long as the app: writes go on after the screen that asked for
 * them is closed.
 */
internal class JournalStrokeRepository(
    private val notebooksDirectory: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val files: FileLayer = DiskFileLayer,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
) : StrokeRepository {
    private val writers = ConcurrentHashMap<UUID, PageWriter>()

    /**
     * The notebooks deleted for good since the app started, unless they came back since. Nothing is
     * written for them.
     */
    private val deletedNotebooks = ConcurrentHashMap.newKeySet<UUID>()
    private val _unsavedPages = MutableStateFlow(emptySet<UUID>())

    /** How many times the edits of each page were written since the app started. */
    private val writeCounts = MutableStateFlow(emptyMap<UUID, Int>())

    override val unsavedPages: StateFlow<Set<UUID>> = _unsavedPages.asStateFlow()

    override suspend fun load(page: Page): PageStrokes =
        withContext(dispatcher) { writer(page).load() }

    override fun save(page: Page, edit: StrokeEdit) {
        // A journal means that the page has received ink.
        if (!edit.isEmpty) writer(page).save(edit)
    }

    override fun compact(page: Page) {
        scope.launch { writer(page).compact() }
    }

    override suspend fun hasInk(page: Page): Boolean =
        withContext(dispatcher) { writer(page).hasInk() }

    override suspend fun saveNewPage(page: Page, strokes: List<Stroke>, images: List<PageImage>) =
        withContext(dispatcher) { writer(page).create(PageContent(strokes, images)) }

    override suspend fun merge(page: Page, copy: PageStrokes): PageStrokes =
        withContext(dispatcher) { writer(page).merge(PageContent(copy.strokes, copy.images)) }

    override suspend fun loadForBackup(page: Page): StoredPage =
        withContext(dispatcher) { writer(page).loadForBackup() }

    override suspend fun replaceDamaged(page: Page, copy: PageStrokes): PageStrokes =
        withContext(dispatcher) {
            writer(page).replaceDamaged(PageContent(copy.strokes, copy.images))
        }

    override suspend fun saveDamagedPage(page: Page, files: List<DamagedFile>) =
        withContext(dispatcher) { writer(page).createDamaged(files) }

    override fun inkVersions(page: Page): Flow<String> =
        writeCounts
            .map { it[page.id] }
            .distinctUntilChanged()
            .map { inkVersion(directory(page), page.id) }
            .distinctUntilChanged()
            .flowOn(dispatcher)

    override suspend fun deleteNotebook(notebookId: UUID) {
        withContext(dispatcher) {
            // Before looking for the writers: one created from now on writes nothing.
            deletedNotebooks.add(notebookId)
            for (writer in writers.values.filter { it.notebookId == notebookId }) {
                writer.close()
                writers.remove(writer.pageId, writer)
            }
            deleteTree(File(notebooksDirectory, notebookId.toString()))
        }
    }

    override fun allowNotebook(notebookId: UUID) {
        deletedNotebooks.remove(notebookId)
    }

    /** Deletes a link itself, never what it points to. */
    private fun deleteTree(file: File) {
        files.list(file).forEach { deleteTree(it) }
        files.delete(file)
    }

    private fun writer(page: Page): PageWriter =
        writers.computeIfAbsent(page.id) {
            PageWriter(page.id, page.notebookId, PageStore(directory(page), page.id, files))
        }

    private fun directory(page: Page) = File(notebooksDirectory, page.notebookId.toString())

    /** The only access to the files of a page. */
    private inner class PageWriter(
        val pageId: UUID,
        val notebookId: UUID,
        private val store: PageStore,
    ) {
        /** Held during every access to [store], so that appends and compaction never overlap. */
        private val mutex = Mutex()

        /** The edits that are not on disk yet. They are removed with [mutex] held. */
        private val pending = ConcurrentLinkedQueue<StrokeEdit>()
        private val wakeUp = Channel<Unit>(Channel.CONFLATED)

        /**
         * Whether the coroutine that writes [pending] runs. Only from the first edit: a page that
         * is only read, by a backup for example, keeps no coroutine for the life of the app.
         */
        private val isWriting = AtomicBoolean(false)

        private fun startWriting() {
            if (!isWriting.compareAndSet(false, true)) return
            scope.launch {
                for (signal in wakeUp) {
                    while (!mutex.withLock { writePending() }) delay(RETRY_DELAY)
                    countWrite()
                }
            }
        }

        private fun countWrite() = writeCounts.update { it + (pageId to (it[pageId] ?: 0) + 1) }

        suspend fun load(): PageStrokes = mutex.withLock { store.read(pending) }

        suspend fun loadForBackup(): StoredPage = mutex.withLock { store.readForBackup(pending) }

        fun save(edit: StrokeEdit) {
            pending.add(edit)
            startWriting()
            wakeUp.trySend(Unit)
        }

        suspend fun compact() {
            mutex.withLock {
                if (writePending() && notebookId !in deletedNotebooks) compactStore()
            }
        }

        /** Waits for the write in progress, then drops the pending edits of a deleted notebook. */
        suspend fun close() {
            mutex.withLock { writePending() }
            wakeUp.close()
        }

        suspend fun hasInk(): Boolean = mutex.withLock { pending.isNotEmpty() || store.hasInk() }

        suspend fun create(content: PageContent) = mutex.withLock {
            if (notebookId in deletedNotebooks) throw IOException("The notebook is deleted")
            store.create(content)
        }

        /** The pending edits go first: the page file must not get ahead of the journal. */
        suspend fun merge(copy: PageContent): PageStrokes = mutex.withLock {
            if (notebookId in deletedNotebooks) throw IOException("The notebook is deleted")
            if (!writePending()) throw IOException("The last edits could not be written")
            store.merge(copy).also { countWrite() }
        }

        /** The pending edits of a damaged page cannot be written: they go after it. */
        suspend fun replaceDamaged(copy: PageContent): PageStrokes = mutex.withLock {
            if (notebookId in deletedNotebooks) throw IOException("The notebook is deleted")
            val isReadable = store.read(emptyList()).readOnly == null
            if (isReadable && !writePending()) {
                throw IOException("The last edits could not be written")
            }
            val repaired = if (isReadable) store.merge(copy) else store.repair(copy)
            if (!isReadable) writePending()
            countWrite()
            if (pending.isEmpty()) repaired else store.read(pending)
        }

        suspend fun createDamaged(damaged: List<DamagedFile>) = mutex.withLock {
            if (notebookId in deletedNotebooks) throw IOException("The notebook is deleted")
            store.createDamaged(damaged)
            countWrite()
        }

        /** Returns false if the pending edits could not be written. */
        private fun writePending(): Boolean {
            if (notebookId in deletedNotebooks) {
                pending.clear()
                _unsavedPages.update { it - pageId }
                return true
            }
            val edits = pending.toList()
            if (edits.isEmpty()) return true
            try {
                store.append(edits)
            } catch (_: IOException) {
                _unsavedPages.update { it + pageId }
                return false
            }
            repeat(edits.size) { pending.remove() }
            _unsavedPages.update { it - pageId }
            if (store.isJournalTooLong) compactStore()
            return true
        }

        private fun compactStore() {
            try {
                store.compact()
            } catch (_: IOException) {
                // Every edit is still in the journal: a later compaction will merge it.
            }
        }
    }
}
