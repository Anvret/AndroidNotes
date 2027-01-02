package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.nio.ByteBuffer
import java.util.UUID

/** What this device has of a notebook. */
internal enum class NotebookPresence {
    LIVE,

    /** In the trash, or being purged. */
    DELETED,
}

/**
 * The ID under which a notebook of a backup comes back (ADR 0006).
 *
 * A notebook that was in the trash already when the backup was made keeps its ID. So does one that
 * this device does not have, or that is not deleted. One that was deleted since comes back as a
 * copy, whose IDs are computed from the old ones: restoring the same backup again finds the copy
 * instead of making another one, and an interrupted restore goes on with it.
 *
 * @param device all the notebooks of this device
 * @param inBackup the IDs of the notebooks of the backup: they are for themselves
 */
internal fun restoredId(
    notebook: Notebook,
    device: Map<UUID, NotebookPresence>,
    inBackup: Set<UUID>,
): UUID {
    if (notebook.deletedAt != null) return notebook.id
    val ids =
        generateSequence(notebook.id) { it.derived(COPY) }
            .filter { it == notebook.id || it !in inBackup }
            // Enough to go past all those of the device, plus some deleted for good in between.
            .take(device.size + MAX_PURGED_COPIES)
            .toList()
    return ids.firstOrNull { device[it] == NotebookPresence.LIVE } ?: ids.first { it !in device }
}

private const val MAX_PURGED_COPIES = 16

/** Any constant. */
private val COPY = UUID.fromString("5a3c0de8-6e1b-4c0a-9f0e-7d2b8a4f1c66")

/** The page in the copy [notebookId], or itself if it is in that notebook already. */
internal fun Page.inNotebook(notebookId: UUID): Page =
    if (this.notebookId == notebookId) this
    else copy(id = id.derived(notebookId), notebookId = notebookId)

internal fun Stroke.inCopy(notebookId: UUID): Stroke = copy(id = id.derived(notebookId))

internal fun PageImage.inCopy(notebookId: UUID): PageImage = copy(id = id.derived(notebookId))

/** Always the same for the same two IDs, and different from any other. */
private fun UUID.derived(space: UUID): UUID =
    UUID.nameUUIDFromBytes(
        ByteBuffer.allocate(4 * Long.SIZE_BYTES)
            .putLong(space.mostSignificantBits)
            .putLong(space.leastSignificantBits)
            .putLong(mostSignificantBits)
            .putLong(leastSignificantBits)
            .array(),
    )
