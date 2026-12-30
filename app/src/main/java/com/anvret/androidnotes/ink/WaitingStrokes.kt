package com.anvret.androidnotes.ink

import java.util.UUID

/**
 * The finished strokes that the wet layer still draws, by the ID [K] it gives them. They are
 * already saved and in the undo history: this only decides when the dry layer draws them instead.
 */
class WaitingStrokes<K>(private val ink: NotebookInk) {
    private val strokeIds = HashMap<K, UUID>()

    val isEmpty: Boolean
        get() = strokeIds.isEmpty()

    fun add(key: K, strokeId: UUID) {
        strokeIds[key] = strokeId
    }

    /** The wet layer gives strokes back. Those it does not know any more are ignored. */
    fun handOver(keys: Set<K>) {
        ink.dry(keys.mapNotNullTo(HashSet()) { strokeIds.remove(it) })
    }

    /** The wet layer goes away with what it draws. */
    fun handOverAll() = handOver(strokeIds.keys.toSet())
}
