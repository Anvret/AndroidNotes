package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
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

    override suspend fun saveNewPage(page: Page, strokes: List<Stroke>) =
        withContext(dispatcher) { writer(page).create(strokes) }

    override fun inkVersions(page: Page): Flow<String> =
        writeCounts
            .map { it[page.id] }
            .distinctUntilChanged()
            .map { inkVersion(directory(page), page.id) }
            .distinctUntilChanged()
            .flowOn(dispatcher)

    private fun writer(page: Page): PageWriter =
        writers.computeIfAbsent(page.id) {
            PageWriter(page.id, PageStore(directory(page), page.id, files))
        }

    private fun directory(page: Page) = File(notebooksDirectory, page.notebookId.toString())

    /** The only access to the files of a page. */
    private inner class PageWriter(private val pageId: UUID, private val store: PageStore) {
        /** Held during every access to [store], so that appends and compaction never overlap. */
        private val mutex = Mutex()

        /** The edits that are not on disk yet. They are removed with [mutex] held. */
        private val pending = ConcurrentLinkedQueue<StrokeEdit>()
        private val wakeUp = Channel<Unit>(Channel.CONFLATED)

        init {
            scope.launch {
                for (signal in wakeUp) {
                    while (!mutex.withLock { writePending() }) delay(RETRY_DELAY)
                    writeCounts.update { it + (pageId to (it[pageId] ?: 0) + 1) }
                }
            }
        }

        suspend fun load(): PageStrokes = mutex.withLock { store.read(pending) }

        fun save(edit: StrokeEdit) {
            pending.add(edit)
            wakeUp.trySend(Unit)
        }

        suspend fun compact() {
            mutex.withLock { if (writePending()) compactStore() }
        }

        suspend fun hasInk(): Boolean = mutex.withLock { pending.isNotEmpty() || store.hasInk() }

        suspend fun create(strokes: List<Stroke>) = mutex.withLock { store.create(strokes) }

        /** Returns false if the pending edits could not be written. */
        private fun writePending(): Boolean {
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
