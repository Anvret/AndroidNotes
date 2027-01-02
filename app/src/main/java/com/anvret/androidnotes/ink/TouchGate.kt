package com.anvret.androidnotes.ink

/**
 * Stops the rest of a touch once the notebook is left. Its view stays a moment under the next
 * screen, and as long as one pointer that landed on it is down, Compose sends it the others too,
 * even those that land on that screen.
 *
 * Nothing here allocates.
 */
class TouchGate {
    private var isClosed = false

    /** From now on, no event goes through until a new touch starts. */
    fun close() {
        isClosed = true
    }

    /** Whether to handle an event. [isFirstDown] if no other pointer was down before it. */
    fun lets(isFirstDown: Boolean): Boolean {
        if (isFirstDown) isClosed = false
        return !isClosed
    }
}
