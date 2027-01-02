package com.anvret.androidnotes.data

import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** How long a notebook stays in the trash before [TrashPurge.purgeExpired] deletes it. */
val TRASH_RETENTION: Duration = 30.days

/**
 * Deletes the notebooks of the trash for good. Once started, a purge always goes to its end: if the
 * app is killed or a file cannot be deleted, the next call of any function finishes it.
 *
 * Each purged notebook leaves a purge mark, which is never removed.
 *
 * All functions fail with a [java.io.IOException] when a notebook could not be purged, after having
 * purged the others.
 */
interface TrashPurge {
    /** Deletes every notebook of the trash. */
    suspend fun emptyTrash()

    /** Deletes the notebooks that are in the trash for more than [TRASH_RETENTION]. */
    suspend fun purgeExpired()

    /**
     * Deletes a notebook that was purged on another device, whether it is in the trash or not. Its
     * purge mark is kept, even if this device never had it.
     */
    suspend fun purgeNotebook(id: UUID)
}
