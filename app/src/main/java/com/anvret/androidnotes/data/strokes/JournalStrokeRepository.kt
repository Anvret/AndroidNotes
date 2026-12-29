package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    /** The notebooks deleted for good since the app started. Nothing is written for them. */
    private val deletedNotebooks = ConcurrentHashMap.newKeySet<UUID>()
    private val _unsavedPages = MutableStateFlow(emptySet<UUID>())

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

    /** Deletes a link itself, never what it points to. */
    private fun deleteTree(file: File) {
        files.list(file).forEach { deleteTree(it) }
        files.delete(file)
    }

    private fun writer(page: Page): PageWriter =
        writers.computeIfAbsent(page.id) {
            PageWriter(
                page.id,
                page.notebookId,
                PageStore(File(notebooksDirectory, page.notebookId.toString()), page.id, files),
            )
        }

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

        init {
            scope.launch {
                for (signal in wakeUp) {
                    while (!mutex.withLock { writePending() }) delay(RETRY_DELAY)
                }
            }
        }

        suspend fun load(): PageStrokes = mutex.withLock { store.read(pending) }

        fun save(edit: StrokeEdit) {
            pending.add(edit)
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
