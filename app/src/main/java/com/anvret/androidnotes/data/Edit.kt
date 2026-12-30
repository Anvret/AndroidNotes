package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.Stroke
import java.util.UUID

/** One undoable user action, already done, as the undo history keeps it. */
sealed interface Edit {
    val pageId: UUID

    /** Doing the reversed edit undoes this one. */
    fun reversed(): Edit
}

/**
 * An action on the ink of a [page]. It holds only the IDs of the strokes: their points stay on
 * disk, where a deleted stroke is kept too.
 */
data class InkEdit(
    val page: Page,
    val added: List<UUID> = emptyList(),
    val deleted: List<UUID> = emptyList(),
) : Edit {
    override val pageId: UUID
        get() = page.id

    override fun reversed() = copy(added = deleted, deleted = added)

    /**
     * What to save to do this edit again, given all the [strokes] of the page as they are now. Only
     * tombstones change, and those already right are left alone.
     */
    fun toStrokeEdit(strokes: List<Stroke>, now: Long): StrokeEdit {
        val restoredIds = added.toSet()
        val deletedIds = deleted.toSet()
        val changed = strokes.mapNotNull { stroke ->
            when {
                stroke.deletedAt != null && stroke.id in restoredIds ->
                    stroke.withDeletedAt(null, now)
                stroke.deletedAt == null && stroke.id in deletedIds ->
                    stroke.withDeletedAt(now, now)
                else -> null
            }
        }
        return StrokeEdit(deletionChanges = changed.map { DeletionChange(it) })
    }
}

/**
 * One action on the ink of several pages, for example an eraser gesture that crosses them. Each
 * page has its own edit.
 */
data class InkEdits(val edits: List<InkEdit>) : Edit {
    /** The page to show after an undo. */
    override val pageId: UUID
        get() = edits.first().pageId

    override fun reversed() = InkEdits(edits.map { it.reversed() })
}
