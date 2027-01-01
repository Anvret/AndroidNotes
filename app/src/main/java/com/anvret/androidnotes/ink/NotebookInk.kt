package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.Edit
import com.anvret.androidnotes.data.ImageChange
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.InkEdits
import com.anvret.androidnotes.data.OpenInk
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Before the last attempt to read a page whose strokes are not saved yet. */
private val RETRY_DELAY = 300.milliseconds

/** In a draft, until the page is read. */
private val NO_DEVICE = UUID(0, 0)
private val NO_INK = PageInk(PageStrokes(emptyList()))

/**
 * The ink of an open notebook: the strokes and the images of its loaded pages, which are always
 * what [StrokeRepository] has, except during an eraser gesture ([Erasing]). Every edit goes through
 * here, so that the screen, the files and the undo [history] agree.
 *
 * A stroke is saved and undoable as soon as the pen is up, even though the wet layer goes on
 * drawing it for up to half a second. On a page still being read, it waits for the end of the read.
 * Until [dry] is called, it is only marked as wet.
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
) : OpenInk {
    /** Told by the view. A merge waits for the end of a touch. */
    val touches = ScreenTouches()

    /** For the [EditorSession], which has the list of the pages. */
    internal val mergedPages = MergedPages()

    private class LoadedPage(var page: Page) {
        /** Null while the page is being read. */
        var ink: PageInk? = null
        var loading: Job? = null

        /** Saved while the page is being read: what is read may or may not contain them. */
        val missedEdits = ArrayList<StrokeEdit>()

        /** The same for what a merge gave. */
        val missedMerges = ArrayList<PageStrokes>()
    }

    /**
     * A stroke finished on a page that is still being read. It gets its place and is saved once the
     * page is known to be writable, never before.
     */
    private class Draft(val page: Page, val stroke: PageStroke) {
        /** Whether it was saved. The history waits for it, so that an undo comes after. */
        val isSaved = CompletableDeferred<Boolean>()
    }

    /** By page ID. */
    private val loadedPages = HashMap<UUID, LoadedPage>()

    /** The finished strokes that the wet layer still draws. */
    private val wetIds = HashSet<UUID>()
    private var knownDeviceId: UUID? = null

    /** The pages asked for. A page with drafts stays a bit longer, until it is read. */
    private var wantedIds = emptySet<UUID>()
    private var drafts: List<Draft> = emptyList()

    private val _readOnlyPages = MutableStateFlow(emptyMap<UUID, ReadOnlyReason>())

    /** The loaded pages that cannot be written on, by ID. */
    val readOnlyPages: StateFlow<Map<UUID, ReadOnlyReason>> = _readOnlyPages.asStateFlow()

    /** Called when the ink of a loaded page changes. Set by the view while it is on screen. */
    var onInkChanged: (() -> Unit)? = null

    /** The same for the [EditorSession], for as long as the notebook is open. */
    internal var onStrokesChanged: (() -> Unit)? = null

    /** Called when a finished stroke cannot be kept: its page turned out to be read-only. */
    var onStrokeRefused: (() -> Unit)? = null

    /** The row of a loaded page, as the last [keepLoaded] gave it, or null if it is not loaded. */
    internal fun loadedPage(pageId: UUID): Page? = loadedPages[pageId]?.page

    /** The ink of a page, or null if it is not loaded. */
    fun pageInk(pageId: UUID): PageInk? = loadedPages[pageId]?.ink

    /** Waits until the page is read, and the strokes finished meanwhile are given to be saved. */
    suspend fun awaitLoaded(pageId: UUID) {
        loadedPages[pageId]?.loading?.join()
    }

    private fun notifyChanged() {
        onStrokesChanged?.invoke()
        onInkChanged?.invoke()
    }

    // Loading

    /** Loads [pages] and unloads all the others. */
    fun keepLoaded(pages: List<Page>) {
        wantedIds = pages.mapTo(HashSet()) { it.id }
        val left = loadedPages.values.filter { it.page.id !in wantedIds && !hasDrafts(it.page.id) }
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
            var ink = withContext(computing) { PageInk(content) }
            // Others can come while these ones are computed.
            while (loaded.missedMerges.isNotEmpty()) {
                val copies = loaded.missedMerges.toList()
                loaded.missedMerges.clear()
                val older = ink
                ink =
                    withContext(computing) {
                        copies.fold(older) { result, copy -> result.mergedWith(copy) }
                    }
            }
            // From here on nothing suspends until the page has its ink.
            val unsaved = if (ink.readOnly == null) erasing?.unsavedEdit(page.id) else null
            loaded.ink =
                (loaded.missedEdits + listOfNotNull(unsaved)).fold(ink) { result, edit ->
                    result.with(edit, wetIds)
                }
            loaded.missedEdits.clear()
            content.readOnly?.let { _readOnlyPages.value += page.id to it }
            settleDrafts(page.id)
            // An undo that waited for the drafts may already have unloaded it.
            val isStillLoaded = loadedPages[page.id] === loaded
            if (isStillLoaded && page.id !in wantedIds) unload(loaded)
            notifyChanged()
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
        // Not read yet, so nothing was written: the compaction would read it all for nothing.
        if (loaded.ink != null || loaded.missedEdits.isNotEmpty()) repository.compact(loaded.page)
    }

    /** Merges the journals of the loaded pages. To call when the app goes to the background. */
    fun compact() {
        // Before, because the app may be killed there.
        erasing?.finish()
        for (loaded in loadedPages.values) repository.compact(loaded.page)
    }

    /**
     * The notebook is left. What is finished is already saved, except on the pages still being
     * read: [saveLastDrafts] must follow, in a scope that outlives the notebook.
     */
    fun close() {
        // The view may go away later: its end of the gesture would come after the compaction.
        erasing?.finish()
        touches.onEnd = null
        touches.end()
        lastDrafts = drafts
        drafts = emptyList()
        keepLoaded(emptyList())
    }

    /** Set by [close], then only read. */
    private var lastDrafts: List<Draft> = emptyList()

    /** Saves the strokes that [close] left. Any thread. Does not use the loaded pages. */
    suspend fun saveLastDrafts() {
        for ((page, drafts) in lastDrafts.groupBy { it.page.id }.values.map { it[0].page to it }) {
            var ink = PageInk(read(page))
            if (ink.readOnly == ReadOnlyReason.UNREADABLE) {
                // Maybe only for a moment, and there is no other chance.
                delay(RETRY_DELAY)
                ink = PageInk(read(page))
            }
            if (ink.readOnly != null) continue
            for (draft in drafts) {
                val edit = StrokeEdit(added = listOf(placed(draft, ink)))
                repository.save(page, edit)
                ink = ink.with(edit)
            }
            repository.compact(page)
        }
    }

    // Writing

    /** The page that receives the stroke being drawn. Its [ink] is null if it is being read. */
    class Target internal constructor(internal val page: Page, internal val ink: PageInk?)

    /**
     * To call when the pen lands on [page]. Null if it is read-only. A page still being read
     * accepts the stroke, and [addWetStroke] tells later whether it can be kept.
     */
    fun target(page: Page): Target? {
        val loaded = loadedPages[page.id] ?: return null
        return if (loaded.ink?.readOnly == null) Target(page, loaded.ink) else null
    }

    /**
     * Saves a finished stroke, at once, or as soon as its page is read. It is wet until [dry] is
     * called with its ID. Returns null if the page turned out to be read-only while it was drawn:
     * then the stroke is refused.
     *
     * @param width in micrometers
     */
    fun addWetStroke(
        target: Target,
        tool: StrokeTool,
        color: Int,
        width: Int,
        opacity: Int?,
        points: StrokePoints,
    ): PageStroke? {
        val page = target.page
        // A page action may have unloaded the page while the pen was down.
        val ink = pageInk(page.id) ?: target.ink
        if (ink?.readOnly != null) return null
        val time = now()
        val stroke =
            Stroke(
                id = UUID.randomUUID(),
                // Both are replaced in a draft.
                deviceId = knownDeviceId ?: NO_DEVICE,
                orderKey = (ink ?: NO_INK).nextOrderKey(),
                createdAt = time,
                updatedAt = time,
                deletedAt = null,
                tool = tool,
                brushVersion = BRUSH_VERSION,
                color = color,
                width = width,
                points = points,
                opacity = opacity,
            )
        wetIds += stroke.id
        if (ink == null) return addDraft(page, stroke)
        save(page, StrokeEdit(added = listOf(stroke)))
        // In the queue of the history now: an undo asked right after undoes this stroke.
        scope.launch { history.perform { InkEdit(page, added = listOf(stroke.id)) } }
        return pageInk(page.id)?.strokes?.find { it.stroke.id == stroke.id }
            ?: PageStroke(stroke, isWet = true)
    }

    private fun addDraft(page: Page, stroke: Stroke): PageStroke {
        val draft = Draft(page, PageStroke(stroke, isWet = true))
        drafts = drafts + draft
        scope.launch {
            history.perform {
                if (draft.isSaved.await()) InkEdit(page, added = listOf(stroke.id)) else null
            }
        }
        // Unloaded while the pen was down: read again, only to save the stroke.
        if (page.id !in loadedPages) load(page)
        return draft.stroke
    }

    private fun hasDrafts(pageId: UUID) = drafts.any { it.page.id == pageId }

    /** The page is read: its drafts are saved above its strokes, or refused. */
    private fun settleDrafts(pageId: UUID) {
        val (settled, others) = drafts.partition { it.page.id == pageId }
        if (settled.isEmpty()) return
        drafts = others
        val canWrite = checkNotNull(pageInk(pageId)).readOnly == null
        if (canWrite) {
            for (draft in settled) {
                val stroke = placed(draft, checkNotNull(pageInk(pageId)))
                val shapes = mapOf(stroke.id to draft.stroke.shape)
                save(draft.page, StrokeEdit(added = listOf(stroke)), shapes)
            }
        }
        // Only now: an undo that waits for them runs at once, and can unload this page.
        for (draft in settled) draft.isSaved.complete(canWrite)
        if (!canWrite) onStrokeRefused?.invoke()
    }

    /** The stroke as it is saved, above all those of [ink]. */
    private fun placed(draft: Draft, ink: PageInk): Stroke =
        draft.stroke.stroke.copy(
            deviceId = checkNotNull(knownDeviceId) { "The page is read-only without it" },
            orderKey = ink.nextOrderKey(),
        )

    /**
     * The strokes to show on a page still being read: finished, and handed over by the wet layer.
     */
    fun dryDrafts(pageId: UUID): List<PageStroke> =
        // Nearly always empty, and asked for at each frame.
        if (drafts.isEmpty()) emptyList()
        else
            drafts
                .filter { it.page.id == pageId && it.stroke.stroke.id !in wetIds }
                .map { it.stroke }

    /** The dry layer draws the strokes [ids] from now on, unless they were deleted meanwhile. */
    fun dry(ids: Set<UUID>) {
        if (ids.isEmpty()) return
        wetIds -= ids
        for (loaded in loadedPages.values) loaded.ink = loaded.ink?.dried(ids)
        notifyChanged()
    }

    // Erasing

    /** The gesture in progress. Its deletions are only in memory. */
    private var erasing: Erasing? = null

    /** To call when the eraser lands. It must be [finished][Erasing.finish], whatever happens. */
    fun startErasing(): Erasing {
        erasing?.finish()
        return Erasing().also { erasing = it }
    }

    /**
     * A gesture that deletes strokes on every page it crosses. They leave the screen at once, but
     * the gesture is one edit, saved when it ends: one record for each page (ADR 0002). The history
     * waits for its end, so an undo asked meanwhile undoes all of it.
     */
    inner class Erasing internal constructor() {
        private inner class ErasedPage(val page: Page) {
            /** By stroke ID, in the order of the gesture. */
            val changes = LinkedHashMap<UUID, DeletionChange>()

            fun toStrokeEdit() = StrokeEdit(deletionChanges = changes.values.toList())
        }

        /** By page ID. */
        private val erasedPages = LinkedHashMap<UUID, ErasedPage>()

        /** Null if nothing could be saved. */
        private val edit = CompletableDeferred<Edit?>()
        private var isFinished = false

        /** Hides [strokes] of the [page], unless it is not loaded or cannot be written on. */
        fun erase(page: Page, strokes: List<PageStroke>) {
            if (strokes.isEmpty() || isFinished) return
            // Being read, or left: the strokes may not be the last ones.
            val loaded = loadedPages[page.id] ?: return
            val ink = loaded.ink ?: return
            if (ink.readOnly != null) return
            if (erasedPages.isEmpty()) scope.launch { history.perform { edit.await() } }
            val time = now()
            val changes = strokes.map { DeletionChange(it.stroke.withDeletedAt(time, time)) }
            changes.associateByTo(
                erasedPages.getOrPut(page.id) { ErasedPage(page) }.changes,
            ) {
                it.strokeId
            }
            loaded.ink = ink.with(StrokeEdit(deletionChanges = changes), wetIds)
            notifyChanged()
        }

        /** What is not saved yet on a page: to do again when it is read during the gesture. */
        internal fun unsavedEdit(pageId: UUID): StrokeEdit? = erasedPages[pageId]?.toStrokeEdit()

        /**
         * The eraser is up, or the gesture was interrupted: what it erased is saved. Does nothing
         * the second time.
         */
        fun finish() {
            if (isFinished) return
            isFinished = true
            erasing = null
            // Loaded again during the gesture, and damaged meanwhile: it shows its strokes again.
            val (saved, refused) =
                erasedPages.values.partition { pageInk(it.page.id)?.readOnly == null }
            for (erased in saved) save(erased.page, erased.toStrokeEdit())
            val edits = saved.map { InkEdit(it.page, deleted = it.changes.keys.toList()) }
            edit.complete(if (edits.size > 1) InkEdits(edits) else edits.firstOrNull())
            if (refused.isNotEmpty()) onStrokeRefused?.invoke()
        }
    }

    // Actions on several strokes

    /**
     * Adds new strokes with the ink of [strokes], in one edit, above all those of the page. They
     * keep their order. The same for [images], among those of the page.
     *
     * @param images new ones, which keep their IDs: their dates and their order are set here. The
     *   page must be registered as a user of their assets before (ADR 0004).
     * @return the new strokes, in the order of [strokes], or null if nothing was done: the page is
     *   not loaded or cannot be written on
     */
    fun add(
        pageId: UUID,
        strokes: List<Stroke>,
        images: List<PageImage> = emptyList(),
    ): List<PageStroke>? {
        val ink = pageInk(pageId) ?: return null
        if (ink.readOnly != null || (strokes.isEmpty() && images.isEmpty())) return null
        val time = now()
        val device = checkNotNull(knownDeviceId) { "The page is read-only without it" }
        var orderKey = ink.nextOrderKey()
        val added = strokes.map { stroke ->
            stroke.asNew(device, orderKey, time).also {
                orderKey = FractionalIndex.between(orderKey, null)
            }
        }
        var imageKey = ink.nextImageKey()
        val addedImages = images.map { image ->
            val new =
                image.copy(
                    deviceId = device,
                    createdAt = time,
                    updatedAt = time,
                    deletedAt = null,
                    orderKey = imageKey,
                )
            imageKey = FractionalIndex.between(imageKey, null)
            ImageChange(before = new.copy(deletedAt = time), after = new)
        }
        return saveChange(pageId, added = added, deleted = emptyList(), time, addedImages)
    }

    private fun Stroke.asNew(deviceId: UUID, orderKey: FractionalIndex, time: Long) =
        copy(
            id = UUID.randomUUID(),
            deviceId = deviceId,
            orderKey = orderKey,
            createdAt = time,
            updatedAt = time,
            deletedAt = null,
        )

    /**
     * Deletes [strokes] and [images] of a page, in one edit. Returns false like [changeTogether]
     * returns null.
     */
    fun delete(
        pageId: UUID,
        strokes: List<PageStroke>,
        images: List<PageImage> = emptyList(),
    ): Boolean {
        val time = now()
        val deleted = images.map { it.copy(deletedAt = time) }
        return changeTogether(pageId, strokes, deleted, change = null) != null
    }

    /**
     * Changes strokes and images of a page together: one edit, one journal record. One of the lists
     * can be empty. The strokes are replaced by changed copies, which are new strokes (ADR 0001) at
     * the same place in the stacking order.
     *
     * @param images the new state of each image, as for [changeImage]: a tombstone deletes it
     * @param change gives the ink of a copy, or null to delete the strokes. The ID, the dates and
     *   the order of the copy are set here.
     * @return the copies, in the order of [strokes], none if they are deleted, or null if nothing
     *   was done: the page is not loaded or cannot be written on, or one of the strokes or images
     *   is gone
     */
    fun changeTogether(
        pageId: UUID,
        strokes: List<PageStroke>,
        images: List<PageImage>,
        change: ((Stroke) -> Stroke)?,
    ): List<PageStroke>? {
        if (strokes.isEmpty() && images.isEmpty()) return null
        val current = if (strokes.isEmpty()) emptyList() else editable(pageId, strokes)
        val ink = pageInk(pageId)
        if (current == null || ink == null || ink.readOnly != null) return null
        val time = now()
        val device = checkNotNull(knownDeviceId) { "The page is read-only without it" }
        val imageChanges = images.map { state ->
            val before =
                ink.images.find { it.id == state.id && it.deletedAt == null } ?: return null
            ImageChange(before, before.changedTo(state, device, time))
        }
        val copies =
            if (change == null) emptyList()
            else current.map { change(it).asNew(device, it.orderKey, time) }
        return saveChange(pageId, added = copies, deleted = current, time, imageChanges)
    }

    /** The [strokes] as they are now, or null if they cannot all be changed. */
    private fun editable(pageId: UUID, strokes: List<PageStroke>): List<Stroke>? {
        val ink = pageInk(pageId) ?: return null
        if (ink.readOnly != null || strokes.isEmpty()) return null
        val current = ink.find(strokes.map { it.stroke.id })?.map { it.stroke }
        return current?.takeIf { it.all { stroke -> stroke.deletedAt == null } }
    }

    /** Returns the strokes [added], as the page now has them. */
    private fun saveChange(
        pageId: UUID,
        added: List<Stroke>,
        deleted: List<Stroke>,
        time: Long,
        images: List<ImageChange> = emptyList(),
    ): List<PageStroke> {
        val page = loadedPages.getValue(pageId).page
        val changes = deleted.map { DeletionChange(it.withDeletedAt(time, time)) }
        val states = images.map { it.after }
        save(page, StrokeEdit(added = added, deletionChanges = changes, images = states))
        val edit =
            InkEdit(
                page,
                added = added.map { it.id },
                deleted = deleted.map { it.id },
                images = images,
            )
        scope.launch { history.perform { edit } }
        if (added.isEmpty()) return emptyList()
        return checkNotNull(pageInk(pageId)?.find(added.map { it.id }))
    }

    // Images

    /**
     * Adds an image over the others of [page], in one edit, wherever it is in the notebook. The
     * page must be registered as a user of the asset before (ADR 0004).
     *
     * @return null if the page cannot be written on
     */
    suspend fun addImage(page: Page, hash: AssetHash, place: ImagePlace): PageImage? {
        awaitLoaded(page.id)
        // Also reads the ID of this device.
        val read = pageInk(page.id) ?: withContext(computing) { PageInk(read(page)) }
        val ink = pageInk(page.id) ?: read
        if (ink.readOnly != null) return null
        val time = now()
        val image =
            PageImage(
                id = UUID.randomUUID(),
                deviceId = checkNotNull(knownDeviceId) { "The page is read-only without it" },
                createdAt = time,
                updatedAt = time,
                deletedAt = null,
                orderKey = ink.nextImageKey(),
                assetHash = hash,
                centerX = place.centerX,
                centerY = place.centerY,
                width = place.width,
                height = place.height,
            )
        saveImage(page, before = image.copy(deletedAt = time), after = image)
        return image
    }

    /**
     * Gives the image of the same ID this [state] (place, order, tombstone...), in one edit.
     *
     * @return its new state, or null if nothing was done: the page is not loaded or cannot be
     *   written on, or the image is gone
     */
    fun changeImage(pageId: UUID, state: PageImage): PageImage? {
        val loaded = loadedPages[pageId] ?: return null
        val ink = loaded.ink ?: return null
        if (ink.readOnly != null) return null
        val current = ink.images.find { it.id == state.id && it.deletedAt == null } ?: return null
        val device = checkNotNull(knownDeviceId) { "The page is read-only without it" }
        val changed = current.changedTo(state, device, now())
        saveImage(loaded.page, before = current, after = changed)
        return changed
    }

    /** Returns false like [changeImage] returns null. */
    fun deleteImage(pageId: UUID, image: PageImage): Boolean =
        changeImage(pageId, image.copy(deletedAt = now())) != null

    private fun saveImage(page: Page, before: PageImage, after: PageImage) {
        save(page, StrokeEdit(images = listOf(after)))
        val edit = InkEdit(page, images = listOf(ImageChange(before, after)))
        scope.launch { history.perform { edit } }
    }

    // Scribble

    /**
     * Deletes the stroke [scribbleId], just finished on [page], with all those it touches: one edit
     * and one record, apart from those of the stroke itself. So the first undo brings back
     * everything, the scribble included, and the next one removes the scribble.
     *
     * What it touches is searched off the main thread. The history waits: an undo asked meanwhile
     * undoes the erasure. The scribble stays ordinary ink if it has nothing to erase, or if its
     * page is still being read: what it covers is not on screen yet.
     *
     * @param findTouched on a worker, gives the IDs of the strokes of the page to erase
     */
    fun eraseScribble(page: Page, scribbleId: UUID, findTouched: (PageInk) -> Set<UUID>) {
        // As it is now: strokes written during the search are above the scribble.
        val covered = pageInk(page.id) ?: return
        scope.launch {
            history.perform {
                val touchedIds = withContext(computing) { findTouched(covered) } - scribbleId
                deleteTouched(page, scribbleId, touchedIds)
            }
        }
    }

    /** Null if nothing was deleted. */
    private fun deleteTouched(page: Page, scribbleId: UUID, touchedIds: Set<UUID>): InkEdit? {
        if (touchedIds.isEmpty()) return null
        // Unloaded or damaged meanwhile: nothing is deleted that is not on screen.
        val ink = pageInk(page.id)
        if (ink == null || ink.readOnly != null) return null
        // The eraser, or another scribble, may have been there meanwhile. Even if nothing else is
        // left, the scribble has done its work and goes away.
        val ids = touchedIds + scribbleId
        val deleted = ink.strokes.map { it.stroke }.filter { it.deletedAt == null && it.id in ids }
        if (deleted.isEmpty()) return null
        val time = now()
        val changes = deleted.map { DeletionChange(it.withDeletedAt(time, time)) }
        save(page, StrokeEdit(deletionChanges = changes))
        return InkEdit(page, deleted = deleted.map { it.id })
    }

    // Undo and redo

    /** See the other [apply]. */
    suspend fun apply(edit: InkEdit) = apply(listOf(edit))

    /**
     * Does [edits] of the history again, or undoes them once reversed: one for each page.
     *
     * @throws IOException if one of the pages cannot be written. Nothing has changed.
     */
    suspend fun apply(edits: List<InkEdit>) {
        // All that can fail comes first.
        val read = edits.associate {
            it.pageId to (loadedContent(it.page) ?: repository.load(it.page))
        }
        val hasImages = edits.any { it.images.isNotEmpty() }
        val device = if (hasImages) knownDeviceId ?: deviceId() else NO_DEVICE
        // The reads take time: a page may have been loaded and changed since.
        val contents = edits.map { loadedContent(it.page) ?: read.getValue(it.pageId) }
        if (contents.any { it.readOnly != null }) throw IOException("The page is read-only")
        val time = now()
        edits.forEachIndexed { index, edit ->
            val content = contents[index]
            val change =
                edit
                    .toStrokeEdit(content.strokes, time)
                    .copy(images = edit.toImages(content.images, device, time))
            if (!change.isEmpty) save(edit.page, change)
        }
    }

    // Merge of another copy of the notebook. It is not in the history.

    override suspend fun awaitSettled(pageId: UUID) {
        do {
            // The end of the read gives the strokes finished meanwhile to be saved.
            awaitLoaded(pageId)
            touches.awaitEnd()
            // The touch may have scrolled away and back: the page is then read again.
        } while (loadedPages[pageId]?.loading?.isActive == true)
    }

    override fun expectPage(page: Page) = mergedPages.expect(page)

    override suspend fun showMerged(pageId: UUID, content: PageStrokes) {
        while (true) {
            val loaded = loadedPages[pageId] ?: return
            val ink = loaded.ink
            if (ink == null) {
                // What is being read may be older.
                loaded.missedMerges += content
                return
            }
            val merged = withContext(computing) { ink.mergedWith(content) }
            touches.awaitEnd()
            // Unless a stroke was written meanwhile: then start again from it.
            if (loadedPages[pageId] !== loaded || loaded.ink !== ink) continue
            if (merged !== ink) {
                loaded.ink = merged
                notifyChanged()
            }
            return
        }
    }

    private fun loadedContent(page: Page): PageStrokes? =
        pageInk(page.id)?.let { ink ->
            PageStrokes(ink.strokes.map { it.stroke }, ink.readOnly, ink.images)
        }

    /** The only way to the files. The page must not be read-only: the edit would wait for ever. */
    private fun save(
        page: Page,
        edit: StrokeEdit,
        shapes: Map<UUID, StrokeShape> = emptyMap(),
    ) {
        repository.save(page, edit)
        val loaded = loadedPages[page.id] ?: return
        val ink = loaded.ink
        if (ink == null) loaded.missedEdits += edit else loaded.ink = ink.with(edit, wetIds, shapes)
        notifyChanged()
    }
}
