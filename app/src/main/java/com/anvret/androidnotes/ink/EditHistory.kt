package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.Edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MAX_EDITS = 200

/** What the undo and redo buttons can do. */
data class EditHistoryState(val canUndo: Boolean = false, val canRedo: Boolean = false)

/**
 * The last [maxEdits] edits of an open notebook, in memory. Edits, undos and redos run one at a
 * time, in the order of the calls: an undo asked while an edit is being saved undoes that edit. One
 * that fails leaves the history as it was, so it always matches what is saved.
 *
 * Main thread only. For ink, to call once the pen is up and the stroke is given to be saved.
 */
class EditHistory(private val maxEdits: Int = MAX_EDITS) {
    /** Its waiters are served in order. */
    private val turn = Mutex()

    /** The last edit of each list is the next one to undo or redo. */
    private val done = ArrayDeque<Edit>()
    private val undone = ArrayDeque<Edit>()

    private val _state = MutableStateFlow(EditHistoryState())
    val state: StateFlow<EditHistoryState> = _state.asStateFlow()

    /**
     * Runs a user action and keeps the edit it returns, or nothing if it is null. A new edit
     * forgets those that could be redone.
     */
    suspend fun <E : Edit> perform(action: suspend () -> E?): E? = turn.withLock {
        val edit = action()
        if (edit != null) {
            done.addLast(edit)
            if (done.size > maxEdits) done.removeFirst()
            undone.clear()
            updateState()
        }
        edit
    }

    /** Gives the last edit, reversed, to [apply]. Does nothing if there is none. */
    suspend fun undo(apply: suspend (Edit) -> Unit) = turn.withLock {
        val edit = done.lastOrNull() ?: return@withLock
        apply(edit.reversed())
        done.removeLast()
        undone.addLast(edit)
        updateState()
    }

    /** Gives the last undone edit to [apply]. Does nothing if there is none. */
    suspend fun redo(apply: suspend (Edit) -> Unit) = turn.withLock {
        val edit = undone.lastOrNull() ?: return@withLock
        apply(edit)
        undone.removeLast()
        done.addLast(edit)
        updateState()
    }

    private fun updateState() {
        _state.value = EditHistoryState(canUndo = done.isNotEmpty(), canRedo = undone.isNotEmpty())
    }
}
