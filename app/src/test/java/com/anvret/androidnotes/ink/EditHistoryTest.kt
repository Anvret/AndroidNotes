package com.anvret.androidnotes.ink

import com.anvret.androidnotes.data.Edit
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.PageEdit
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditHistoryTest {
    private val history = EditHistory()
    private val page = testPages(1).single()

    /** What the history asked to do, in order. */
    private val applied = mutableListOf<Edit>()

    @Test
    fun `edits of pages and of ink are undone from the last one, then redone`() = runTest {
        val drawing = InkEdit(page, added = listOf(UUID.randomUUID()))
        val pageEdit = PageEdit(before = page, after = page.copy(updatedAt = 1))
        assertEquals(EditHistoryState(), history.state.value)
        history.perform { drawing }
        history.perform { pageEdit }
        assertEquals(EditHistoryState(canUndo = true), history.state.value)

        undo()
        assertEquals(EditHistoryState(canUndo = true, canRedo = true), history.state.value)
        undo()
        assertEquals(EditHistoryState(canRedo = true), history.state.value)
        undo()
        redo()
        redo()
        redo()

        val expected = listOf(pageEdit.reversed(), drawing.reversed(), drawing, pageEdit)
        assertEquals(expected, applied)
        assertEquals(EditHistoryState(canUndo = true), history.state.value)
    }

    @Test
    fun `only the last 200 edits are kept`() = runTest {
        val edits = List(201) { newEdit() }
        for (edit in edits) history.perform { edit }

        repeat(201) { undo() }

        assertEquals(edits.drop(1).reversed().map { it.reversed() }, applied)
    }

    @Test
    fun `a new edit clears the redo, an action that changed nothing does not`() = runTest {
        history.perform { newEdit() }
        undo()

        history.perform<Edit> { null }
        assertEquals(EditHistoryState(canRedo = true), history.state.value)

        history.perform { newEdit() }
        assertEquals(EditHistoryState(canUndo = true), history.state.value)
    }

    @Test
    fun `a failure changes nothing and can be tried again`() = runTest {
        val edit = newEdit()
        history.perform { edit }

        assertFails { history.undo { throw IOException("full") } }
        assertFails { history.perform<Edit> { throw IOException("full") } }
        assertEquals(EditHistoryState(canUndo = true), history.state.value)
        undo()
        assertFails { history.redo { throw IOException("full") } }
        assertEquals(EditHistoryState(canRedo = true), history.state.value)
        redo()

        assertEquals(listOf(edit.reversed(), edit), applied)
    }

    @Test
    fun `everything runs one at a time, in the order asked`() = runTest {
        val first = newEdit()
        val second = newEdit()
        val saving = CompletableDeferred<Unit>()
        history.perform { first }
        launch {
            history.perform {
                saving.await()
                second
            }
        }
        launch { undo() }
        launch { undo() }
        launch { redo() }
        runCurrent()
        assertEquals(emptyList<Edit>(), applied)

        saving.complete(Unit)
        runCurrent()

        assertEquals(listOf(second.reversed(), first.reversed(), first), applied)
    }

    private suspend fun undo() = history.undo { applied += it }

    private suspend fun redo() = history.redo { applied += it }

    private fun newEdit() = InkEdit(page, added = listOf(UUID.randomUUID()))

    private suspend fun assertFails(action: suspend () -> Unit) {
        var failure: IOException? = null
        try {
            action()
        } catch (e: IOException) {
            failure = e
        }
        assertEquals("full", failure?.message)
    }
}
