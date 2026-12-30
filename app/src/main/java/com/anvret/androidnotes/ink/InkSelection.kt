package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.Stroke
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The ink of a page in two parts, so that a move draws none of it again: what stays in place, and
 * the strokes that move. [strokes] are where they were when they were lifted.
 */
class LiftedInk internal constructor(ink: PageInk, ids: Set<UUID>) {
    val base: PageInk = ink.filter { it.stroke.id !in ids }
    val strokes: PageInk = ink.filter { it.stroke.id in ids }

    /** Around [strokes]. */
    val bounds: MmBox = boundsOf(strokes.strokes)
}

private fun boundsOf(strokes: List<PageStroke>) =
    MmBox(
        strokes.minOf { it.shape.bounds.left },
        strokes.minOf { it.shape.bounds.top },
        strokes.maxOf { it.shape.bounds.right },
        strokes.maxOf { it.shape.bounds.bottom },
    )

/**
 * Selected strokes, all on one page. Only the distance of the move in progress changes: anything
 * else makes another object.
 */
class SelectedStrokes
internal constructor(
    val pageId: UUID,
    internal val pageSize: PageSize,
    /** As they are saved, in drawing order. */
    val strokes: List<PageStroke>,
    /** The ink of the page they were taken from. */
    val ink: PageInk,
    val lifted: LiftedInk,
    // How far they are from [lifted], in micrometers, without the move in progress.
    internal val savedX: Int,
    internal val savedY: Int,
) {
    internal val ids: Set<UUID> = strokes.mapTo(HashSet()) { it.stroke.id }
    private val limits = MoveLimits.of(strokes, pageSize)

    /** Around the [strokes], without the move in progress. */
    val bounds: MmBox = boundsOf(strokes)

    /** The stylus is moving them. Nothing is saved until it is up. */
    var isMoving = false
        private set

    // The move in progress, in micrometers.
    var moveX = 0
        private set

    var moveY = 0
        private set

    // From [lifted] to where they are on screen, in millimeters.
    val liftedXMm: Float
        get() = (savedX + moveX) / MICROMETERS_PER_MM

    val liftedYMm: Float
        get() = (savedY + moveY) / MICROMETERS_PER_MM

    /** Other strokes, which look like [lifted] once moved this far. */
    internal fun with(strokes: List<PageStroke>, ink: PageInk, savedX: Int, savedY: Int) =
        SelectedStrokes(pageId, pageSize, strokes, ink, lifted, savedX, savedY)

    internal fun moveTo(dx: Int, dy: Int) {
        isMoving = true
        moveX = limits.clampX(dx)
        moveY = limits.clampY(dy)
    }

    internal fun stopMoving() {
        isMoving = false
        moveX = 0
        moveY = 0
    }
}

/**
 * The strokes chosen with the lasso, and what is done to them. Each action is one edit of [ink].
 * The copies made by an action become the selection.
 *
 * The selection is dropped as soon as one of its strokes is gone (undo, eraser) or its page is no
 * longer loaded or writable. It outlives the view, so a rotation keeps it. Main thread only.
 */
class InkSelection(private val ink: NotebookInk) {
    /** Null if there is none. */
    var selected: SelectedStrokes? = null
        private set

    private val _isActive = MutableStateFlow(false)

    /** Whether there is a selection, for what Compose shows. */
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    /** Called when the selection is no longer the same. Set by the view while it is on screen. */
    var onChanged: (() -> Unit)? = null

    /** An action of the selection itself is being saved: the strokes gone are not a surprise. */
    private var isActing = false

    /** Selects [strokes] of [page], or nothing if there are none. */
    fun select(page: Page, strokes: List<PageStroke>) {
        val pageInk = ink.pageInk(page.id)
        set(
            if (strokes.isEmpty() || pageInk == null) null
            else selectionOf(page.id, page.size, strokes, pageInk),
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
        if (isActing || pageInk === selected.ink) return
        if (pageInk == null || pageInk.readOnly != null) {
            clear()
            return
        }
        val strokes =
            pageInk.strokes.filter {
                it.stroke.deletedAt == null && it.stroke.id in selected.ids
            }
        if (strokes.size != selected.strokes.size) {
            clear()
            return
        }
        // What shows is the same: its pictures are still good.
        val isSame =
            pageInk.origin === selected.ink.origin && pageInk.version == selected.ink.version
        val followed =
            if (isSame) selected.with(strokes, pageInk, selected.savedX, selected.savedY)
            else selectionOf(selected.pageId, selected.pageSize, strokes, pageInk)
        if (selected.isMoving) followed.moveTo(selected.moveX, selected.moveY)
        set(followed)
    }

    // Moving

    /** Shows the strokes this far from where they are, in micrometers, as far as they can go. */
    fun moveTo(dx: Int, dy: Int) {
        selected?.moveTo(dx, dy)
    }

    /** They stay where they are shown: that is one edit, or none if they did not move. */
    fun finishMove() {
        val selected = selected ?: return
        val dx = selected.moveX
        val dy = selected.moveY
        selected.stopMoving()
        if (dx == 0 && dy == 0) return
        val copies = replace { it.copy(points = it.points.movedBy(dx, dy)) } ?: return
        val pageInk = checkNotNull(ink.pageInk(selected.pageId))
        // The strokes that were wet when they were lifted are not among those lifted.
        val canKeepLifted = selected.strokes.all { it.isShown }
        set(
            if (canKeepLifted) {
                selected.with(copies, pageInk, selected.savedX + dx, selected.savedY + dy)
            } else {
                selectionOf(selected.pageId, selected.pageSize, copies, pageInk)
            },
        )
    }

    /** They go back to where they were. Nothing is saved. */
    fun cancelMove() {
        selected?.stopMoving()
    }

    // Other actions

    fun delete() {
        val selected = selected ?: return
        acting { ink.delete(selected.pageId, selected.strokes) }
        clear()
    }

    /** Returns null, without a selection any more, if the strokes could not be changed. */
    private fun replace(change: (Stroke) -> Stroke): List<PageStroke>? {
        val selected = selected ?: return null
        val copies = acting { ink.replace(selected.pageId, selected.strokes, change) }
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
        this.selected = selected
        _isActive.value = selected != null
        onChanged?.invoke()
    }
}

private fun selectionOf(
    pageId: UUID,
    pageSize: PageSize,
    strokes: List<PageStroke>,
    ink: PageInk,
): SelectedStrokes {
    val ids = strokes.mapTo(HashSet()) { it.stroke.id }
    return SelectedStrokes(pageId, pageSize, strokes, ink, LiftedInk(ink, ids), 0, 0)
}
