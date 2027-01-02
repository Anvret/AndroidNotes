package com.anvret.androidnotes.ink

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.yield

/**
 * Whether the stylus or a finger touches the pages, for what must wait until nothing does. It costs
 * nothing to the events of a stroke: [start] and [end] only write a field, unless someone waits.
 * Main thread only.
 */
class ScreenTouches {
    var isDown = false
        private set

    /** Called at each [end], before those who wait. Set by the [EditorSession]. */
    internal var onEnd: (() -> Unit)? = null

    /** Null if nobody waits. */
    private var ended: CompletableDeferred<Unit>? = null

    /** The first pointer lands. */
    fun start() {
        isDown = true
    }

    /** The last pointer is lifted, or its end will never come. To call once it is handled. */
    fun end() {
        isDown = false
        onEnd?.invoke()
        ended?.complete(Unit)
        ended = null
    }

    /** Returns at a moment when nothing touches the pages. */
    suspend fun awaitEnd() {
        while (isDown) {
            (ended ?: CompletableDeferred<Unit>().also { ended = it }).await()
            // Not inside the event that ended the touch.
            yield()
        }
    }
}
