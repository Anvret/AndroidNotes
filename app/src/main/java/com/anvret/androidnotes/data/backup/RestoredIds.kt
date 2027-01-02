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

    /** In the trash. */
    TRASHED,
}

/** The notebooks of this device, when a restore looks for the ID of one of the backup. */
internal class DeviceNotebooks(
    val present: Map<UUID, NotebookPresence>,
    /** Those with a purge mark, or whose purge has started. Their IDs never come back. */
    val purged: Set<UUID> = emptySet(),
)

/**
 * The ID under which a notebook of a backup comes back (ADR 0006).
 *
 * One that this device never had, or that is not deleted here, keeps its ID. One that was put in
 * the trash or purged since comes back as a copy, whose IDs are computed from the old ones:
 * restoring the same backup again finds the copy instead of making another one, and an interrupted
 * restore goes on with it. If that copy was deleted too, the next one is used.
 *
 * A notebook that was in the trash already when the backup was made keeps its ID as long as it is
 * not purged here: nothing was deleted since.
 *
 * @param inBackup the IDs of the notebooks of the backup: they are for themselves
 */
internal fun restoredId(
    notebook: Notebook,
    device: DeviceNotebooks,
    inBackup: Set<UUID>,
): UUID {
    // Even if a copy of it is here: that one came from elsewhere, and is for itself.
    if (notebook.id !in device.present && notebook.id !in device.purged) return notebook.id
    val ids =
        generateSequence(0) { it + 1 }
            .map { if (it == 0) notebook.id else notebook.id.copyId(it) }
            .filter { it == notebook.id || it !in inBackup }
            // Enough to go past all those of the device, plus some that another backup had itself.
            .take(device.present.size + device.purged.size + SPARE_IDS)
            .filter { it !in device.purged }
            .toList()
    if (notebook.deletedAt != null) return ids.first()
    return ids.firstOrNull { device.present[it] == NotebookPresence.LIVE }
        ?: ids.first { it !in device.present }
}

private const val SPARE_IDS = 16

/** Any constant. */
private val COPY = UUID.fromString("5a3c0de8-6e1b-4c0a-9f0e-7d2b8a4f1c66")

/**
 * The ID of the copy [number] of a notebook, from 1. Not computed from that of the copy before: the
 * copies of a notebook and those of its first copy would be the same ones.
 */
private fun UUID.copyId(number: Int): UUID =
    derived(UUID(COPY.mostSignificantBits, COPY.leastSignificantBits + number - 1))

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
