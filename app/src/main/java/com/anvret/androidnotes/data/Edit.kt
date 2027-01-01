package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.util.UUID

/** One undoable user action, already done, as the undo history keeps it. */
sealed interface Edit {
    val pageId: UUID

    /** Doing the reversed edit undoes this one. */
    fun reversed(): Edit
}

/** The states of an image around an edit. An image that the edit adds is deleted in [before]. */
data class ImageChange(val before: PageImage, val after: PageImage)

/**
 * An action on the ink of a [page], its images or both. It holds only the IDs of the strokes: their
 * points stay on disk, where a deleted stroke is kept too. An image is small, so it holds it all.
 */
data class InkEdit(
    val page: Page,
    val added: List<UUID> = emptyList(),
    val deleted: List<UUID> = emptyList(),
    val images: List<ImageChange> = emptyList(),
) : Edit {
    override val pageId: UUID
        get() = page.id

    override fun reversed() =
        copy(
            added = deleted,
            deleted = added,
            images = images.map { ImageChange(before = it.after, after = it.before) },
        )

    /**
     * What to save to give the images of this edit their state after it, given all the [current]
     * ones of the page. Those already right are left alone.
     */
    fun toImages(current: List<PageImage>, deviceId: UUID, now: Long): List<PageImage> =
        images.mapNotNull { change ->
            val image = current.find { it.id == change.after.id } ?: change.before
            val changed = image.changedTo(change.after, deviceId, now)
            changed.takeIf { it != image.changedTo(image, deviceId, now) }
        }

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
