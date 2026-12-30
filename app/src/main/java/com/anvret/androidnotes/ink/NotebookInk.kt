package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The ink of an open notebook: the strokes of its loaded pages, which are always what
 * [StrokeRepository] has. Every edit goes through here, so that the screen, the files and the undo
 * [history] agree.
 *
 * A stroke is saved and undoable as soon as the pen is up, even though the wet layer goes on
 * drawing it for up to half a second. Until [dry] is called, it is only marked as wet.
 *
 * Main thread only. [scope] ends when the notebook is closed; what is given to the repository is
 * written all the same.
 */
class NotebookInk(
    private val repository: StrokeRepository,
    private val scope: CoroutineScope,
    private val history: EditHistory,
    private val deviceId: suspend () -> UUID,
    private val now: () -> Long = System::currentTimeMillis,
    /** Where the strokes of a page are measured when it is loaded. */
    private val computing: CoroutineDispatcher = Dispatchers.Default,
) {
    private class LoadedPage(var page: Page) {
        /** Null while the page is being read. */
        var ink: PageInk? = null
        var loading: Job? = null

        /** Saved while the page is being read: what is read may or may not contain them. */
        val missedEdits = ArrayList<StrokeEdit>()
    }

    /** By page ID. */
    private val loadedPages = HashMap<UUID, LoadedPage>()

    /** The finished strokes that the wet layer still draws. */
    private val wetIds = HashSet<UUID>()
    private var knownDeviceId: UUID? = null

    private val _readOnlyPages = MutableStateFlow(emptyMap<UUID, ReadOnlyReason>())

    /** The loaded pages that cannot be written on, by ID. */
    val readOnlyPages: StateFlow<Map<UUID, ReadOnlyReason>> = _readOnlyPages.asStateFlow()

    /** Called when the ink of a loaded page changes. Set by the view while it is on screen. */
    var onInkChanged: (() -> Unit)? = null

    /** The ink of a page, or null if it is not loaded. */
    fun pageInk(pageId: UUID): PageInk? = loadedPages[pageId]?.ink

    // Loading

    /** Loads [pages] and unloads all the others. */
    fun keepLoaded(pages: List<Page>) {
        val ids = pages.mapTo(HashSet()) { it.id }
        val left = loadedPages.values.filter { it.page.id !in ids }
        left.forEach { unload(it) }
        for (page in pages) {
            val loaded = loadedPages[page.id]
            if (loaded == null) load(page) else loaded.page = page
        }
    }

    private fun load(page: Page) {
        val loaded = LoadedPage(page)
        loadedPages[page.id] = loaded
        loaded.loading = scope.launch {
            val content = read(page)
            val ink = withContext(computing) { PageInk(content) }
            loaded.ink = loaded.missedEdits.fold(ink) { result, edit -> result.with(edit, wetIds) }
            loaded.missedEdits.clear()
            content.readOnly?.let { _readOnlyPages.value += page.id to it }
            onInkChanged?.invoke()
        }
    }

    private suspend fun read(page: Page): PageStrokes {
        val content =
            try {
                repository.load(page)
            } catch (_: IOException) {
                // Its strokes are unknown: nothing must be written.
                return PageStrokes(emptyList(), ReadOnlyReason.UNREADABLE)
            }
        try {
            if (knownDeviceId == null) knownDeviceId = deviceId()
        } catch (_: IOException) {
            // A stroke cannot be saved without it. The next page to load tries again.
            return content.copy(readOnly = content.readOnly ?: ReadOnlyReason.UNREADABLE)
        }
        return content
    }

    private fun unload(loaded: LoadedPage) {
        loaded.loading?.cancel()
        loadedPages.remove(loaded.page.id)
        _readOnlyPages.value -= loaded.page.id
        repository.compact(loaded.page)
    }

    /** Merges the journals of the loaded pages. To call when the app goes to the background. */
    fun compact() {
        for (loaded in loadedPages.values) repository.compact(loaded.page)
    }

    /** The notebook is left. Everything finished is already saved. */
    fun close() = keepLoaded(emptyList())

    // Writing

    /** The page that receives the stroke being drawn. */
    inner class Target internal constructor(internal val page: Page, private val ink: PageInk) {
        /** A page action may have unloaded the page while the pen was down. */
        internal fun nextOrderKey() = (pageInk(page.id) ?: ink).nextOrderKey()
    }

    /**
     * To call when the pen lands on [page]. Null if it cannot be written on: it is read-only, or
     * not loaded yet, and then nothing says that it can be written.
     */
    fun target(page: Page): Target? {
        val ink = pageInk(page.id) ?: return null
        return if (ink.readOnly == null) Target(page, ink) else null
    }

    /**
     * Saves a finished stroke, at once. It is wet until [dry] is called with its ID.
     *
     * @param width in micrometers
     */
    fun addWetStroke(
        target: Target,
        tool: StrokeTool,
        color: Int,
        width: Int,
        points: StrokePoints,
    ): PageStroke {
        val time = now()
        val stroke =
            Stroke(
                id = UUID.randomUUID(),
                deviceId = checkNotNull(knownDeviceId) { "No page was loaded" },
                createdAt = time,
                updatedAt = time,
                deletedAt = null,
                orderKey = target.nextOrderKey(),
                tool = tool,
                brushVersion = BRUSH_VERSION,
                color = color,
                width = width,
                points = points,
            )
        wetIds += stroke.id
        save(target.page, StrokeEdit(added = listOf(stroke)))
        // In the queue of the history now: an undo asked right after undoes this stroke.
        scope.launch { history.perform { InkEdit(target.page, added = listOf(stroke.id)) } }
        return pageInk(target.page.id)?.strokes?.find { it.stroke.id == stroke.id }
            ?: PageStroke(stroke, isWet = true)
    }

    /** The dry layer draws the strokes [ids] from now on, unless they were deleted meanwhile. */
    fun dry(ids: Set<UUID>) {
        if (ids.isEmpty()) return
        wetIds -= ids
        for (loaded in loadedPages.values) loaded.ink = loaded.ink?.dried(ids)
        onInkChanged?.invoke()
    }

    /**
     * Does an edit of the history again, or undoes it once reversed.
     *
     * @throws IOException if the page cannot be written. Nothing has changed.
     */
    suspend fun apply(edit: InkEdit) {
        val ink = pageInk(edit.pageId)
        val content =
            if (ink != null) PageStrokes(ink.strokes.map { it.stroke }, ink.readOnly)
            else repository.load(edit.page)
        if (content.readOnly != null) throw IOException("The page is read-only")
        val change = edit.toStrokeEdit(content.strokes, now())
        if (!change.isEmpty) save(edit.page, change)
    }

    /** The only way to the files. The page must not be read-only: the edit would wait for ever. */
    private fun save(page: Page, edit: StrokeEdit) {
        repository.save(page, edit)
        val loaded = loadedPages[page.id] ?: return
        val ink = loaded.ink
        if (ink == null) loaded.missedEdits += edit else loaded.ink = ink.with(edit, wetIds)
        onInkChanged?.invoke()
    }
}
