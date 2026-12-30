package com.anvret.androidnotes.ink

/** A set of pointer IDs, which Android keeps between 0 and 31. It never allocates. */
class PointerSet {
    private var bits = 0

    operator fun contains(id: Int): Boolean = bits and (1 shl id) != 0

    fun add(id: Int) {
        bits = bits or (1 shl id)
    }

    /** Returns whether [id] was in the set. */
    fun remove(id: Int): Boolean {
        val found = id in this
        bits = bits and (1 shl id).inv()
        return found
    }

    fun clear() {
        bits = 0
    }
}
