package com.anvret.androidnotes.data

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** How long a notebook stays in the trash before [TrashPurge.purgeExpired] deletes it. */
val TRASH_RETENTION: Duration = 30.days

/**
 * Deletes the notebooks of the trash for good. Once started, a purge always goes to its end: if the
 * app is killed or a file cannot be deleted, the next call of either function finishes it.
 *
 * Both functions fail with a [java.io.IOException] when a notebook could not be purged, after
 * having purged the others.
 */
interface TrashPurge {
    /** Deletes every notebook of the trash. */
    suspend fun emptyTrash()

    /** Deletes the notebooks that are in the trash for more than [TRASH_RETENTION]. */
    suspend fun purgeExpired()
}
