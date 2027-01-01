package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokeTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The strokes and images chosen with the lasso, and what is done to them. Each action is one edit
 * of [ink]. The strokes made by an action become the selection, with the images it changed.
 *
 * The selection is dropped as soon as one of its strokes is gone (undo, eraser), one of its images
 * is changed by something else, or its page is no longer loaded or writable. It outlives the view,
 * so a rotation keeps it. Main thread only.
 */
class InkSelection(private val ink: NotebookInk) {
    /** Null if there is none. */
    var selected: SelectedStrokes? = null
        private set

    private val _isActive = MutableStateFlow(false)

    /** Whether there is a selection, for what Compose shows. */
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _hasStrokes = MutableStateFlow(false)

    /** Whether there are strokes in it: images alone have no color to change. */
    val hasStrokes: StateFlow<Boolean> = _hasStrokes.asStateFlow()

    /** Called when there is a selection, or none any more. Set by the [EditorSession]. */
    internal var onActiveChanged: ((isActive: Boolean) -> Unit)? = null

    /** Called when the selection is no longer the same. Set by the view while it is on screen. */
    var onChanged: (() -> Unit)? = null

    /** For this notebook only, and until it is closed. */
    var copied: CopiedStrokes? = null
        private set

    /** Whether something was copied, that [paste] can add to a page. */
    val hasCopy: Boolean
        get() = copied != null

    /** An action of the selection itself is being saved: what changes is not a surprise. */
    private var isActing = false

    /** Selects [strokes] and [images] of [page], or nothing if there are none. */
    fun select(page: Page, strokes: List<PageStroke>, images: List<PageImage> = emptyList()) {
        val pageInk = ink.pageInk(page.id)
        set(
            if ((strokes.isEmpty() && images.isEmpty()) || pageInk == null) null
            else selectionOf(page.id, page.size, strokes, images, pageInk),
        )
    }

    fun clear() {
        // What draws it may still hold it for a moment.
        selected?.stopMoving()
        set(null)
    }

    /** The ink or the pages changed. */
    internal fun follow() {
        val selected = selected ?: return
        val pageInk = ink.pageInk(selected.pageId)
        if (isActing) return
        // A merge gave the page another paper: the limits of the selection are not the same.
        val page = ink.loadedPage(selected.pageId)
        if (page != null && page.size != selected.pageSize) {
            clear()
            return
        }
        if (pageInk === selected.ink) return
        if (pageInk == null || pageInk.readOnly != null) {
            clear()
            return
        }
        val strokes =
            pageInk.strokes.filter {
                it.stroke.deletedAt == null && it.stroke.id in selected.ids
            }
        if (
            strokes.size != selected.strokes.size || pageInk.imagesOf(selected) != selected.images
        ) {
            clear()
            return
        }
        // What shows is the same: its pictures are still good.
        val isSame =
            pageInk.origin === selected.ink.origin && pageInk.version == selected.ink.version
        val followed =
            if (isSame) selected.with(strokes, selected.images, pageInk, 0, 0)
            else selected.liftedAgain(strokes, selected.images, pageInk, 0, 0)
        if (selected.isMoving) followed.goOnWith(selected)
        set(followed)
    }

    private fun PageInk.imagesOf(selected: SelectedStrokes): List<PageImage> =
        if (selected.images.isEmpty()) emptyList() else images.filter { it.id in selected.imageIds }

    // Moving, resizing and turning

    /**
     * Shows what is selected this far from where they are, in micrometers, as far as they can go.
     */
    fun moveTo(dx: Int, dy: Int) {
        selected?.moveTo(dx, dy)
    }

    /** See [SelectedStrokes.resizeBy]. Always from the size they had before. */
    fun resizeBy(corner: SelectionHandle, dx: Int, dy: Int, keepsWidths: Boolean) {
        selected?.resizeBy(corner, dx, dy, keepsWidths)
    }

    /** See [SelectedStrokes.turnBy]. Always from the direction they had before. */
    fun turnBy(degrees: Double) {
        selected?.turnBy(degrees)
    }

    /** They stay as they are shown: that is one edit, or none if nothing changed. */
    fun finishMove() {
        val selected = selected ?: return
        val change = selected.change
        if (!selected.isMoving || change.isIdentity) {
            selected.stopMoving()
            return
        }
        val keepsWidths = selected.keepsWidths
        // The change is still on screen meanwhile, and stays there until the page shows it.
        val images = selected.images.map { it.changedBy(change) }
        val changed = replace(images) { it.changedBy(change, keepsWidths) } ?: return
        val pageInk = checkNotNull(ink.pageInk(selected.pageId))
        if (!change.isMove) {
            selectChanged(selected, changed, selected.turnAfterChange())
            return
        }
        val dx = change.x.toInt()
        val dy = change.y.toInt()
        // The strokes that were wet when they were lifted are not among those lifted.
        val canKeepLifted = selected.strokes.all { it.isShown }
        set(
            if (canKeepLifted) selected.with(changed, pageInk.imagesOf(selected), pageInk, dx, dy)
            else selected.liftedAgain(changed, pageInk.imagesOf(selected), pageInk, dx, dy),
        )
    }

    /** They go back to what they were. Nothing is saved. */
    fun cancelMove() {
        selected?.stopMoving()
    }

    // Other actions

    fun delete() {
        val selected = selected ?: return
        acting { ink.delete(selected.pageId, selected.strokes, selected.images) }
        clear()
    }

    /** The color of the selected strokes: that of the first one if they are not all the same. */
    val color: Int?
        get() = selected?.strokes?.firstOrNull()?.stroke?.color

    /** The tools the selected strokes were drawn with. */
    val tools: Set<StrokeTool>
        get() = selected?.strokes.orEmpty().mapTo(LinkedHashSet()) { it.stroke.tool }

    /** Gives an opaque real [color] to all the strokes, which keep their tool. Not to images. */
    fun recolor(color: Int) {
        val selected = selected ?: return
        if (selected.strokes.all { it.stroke.color == color }) return
        val changed = replace(images = emptyList()) { it.copy(color = color) } ?: return
        selectChanged(selected, changed, selected.turn)
    }

    /** Remembers the strokes and the images for [paste]. */
    fun copy() {
        val selected = selected ?: return
        copied =
            CopiedStrokes(
                selected.strokes.map { it.stroke },
                selected.images,
                selected.visibleBounds,
            )
    }

    /**
     * Adds what was [copied] to [page], in one edit, and selects it. The strokes go above its ink,
     * and the images above its images. The page must be registered as a user of the
     * [assets][CopiedStrokes.assets] of the copy before.
     *
     * @param xMm where its middle goes, in millimeters, as near as it can be
     * @return false if nothing was done: nothing was copied, or the page is not loaded or cannot be
     *   written on
     */
    fun paste(
        page: Page,
        xMm: Float,
        yMm: Float,
        copied: CopiedStrokes? = this.copied,
    ): Boolean {
        val placed = copied?.placedOn(page.size, xMm, yMm) ?: return false
        val strokes = ink.add(page.id, placed.strokes, placed.images) ?: return false
        val ids = placed.images.mapTo(HashSet()) { it.id }
        val images = ink.pageInk(page.id)?.images.orEmpty().filter { it.id in ids }
        select(page, strokes, images)
        return true
    }

    /**
     * Selects [changed], made from the strokes of [selected]. They look different: the pictures of
     * those cannot be used any more, except where they are held on screen.
     */
    private fun selectChanged(
        selected: SelectedStrokes,
        changed: List<PageStroke>,
        turn: SelectionTurn,
    ) {
        val pageInk = checkNotNull(ink.pageInk(selected.pageId))
        set(
            selectionOf(
                selected.pageId,
                selected.pageSize,
                changed,
                pageInk.imagesOf(selected),
                pageInk,
                turn = turn,
                madeFrom = selected.lifted.position,
            ),
        )
    }

    /**
     * Changes the strokes, and gives the [images] their new state. Returns null, without a
     * selection any more, if they could not be changed.
     */
    private fun replace(
        images: List<PageImage>,
        change: (Stroke) -> Stroke,
    ): List<PageStroke>? {
        val selected = selected ?: return null
        val copies = acting {
            ink.changeTogether(selected.pageId, selected.strokes, images, change)
        }
        if (copies == null) clear()
        return copies
    }

    private inline fun <T> acting(action: () -> T): T {
        isActing = true
        try {
            return action()
        } finally {
            isActing = false
        }
    }

    private fun set(selected: SelectedStrokes?) {
        if (selected === this.selected) return
        val changesActive = (selected != null) != (this.selected != null)
        this.selected = selected
        _isActive.value = selected != null
        _hasStrokes.value = selected != null && selected.strokes.isNotEmpty()
        if (changesActive) onActiveChanged?.invoke(selected != null)
        onChanged?.invoke()
    }
}
