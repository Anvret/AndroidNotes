package com.anvret.androidnotes.ui.trash

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.FakeNotebookRepository
import com.anvret.androidnotes.data.TrashPurge
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val DAY = 24 * 60 * 60 * 1000L

class TrashViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val now = 100 * DAY
    private val repository = FakeNotebookRepository()
    private val viewModel by lazy { TrashViewModel(repository, FakeTrashPurge()) { now } }

    private val state
        get() = viewModel.uiState.value

    private val titles
        get() = state.notebooks?.map { it.title }

    @Test
    fun `an empty trash is loaded, not loading`() {
        add("Kept", deletedAt = null)

        assertEquals(TrashUiState(notebooks = emptyList()), state)
    }

    @Test
    fun `the days left are rounded up and never negative`() {
        add("Now", deletedAt = now)
        add("Yesterday", deletedAt = now - DAY)
        add("Last hour", deletedAt = now - 30 * DAY + 1)
        add("Expired", deletedAt = now - 40 * DAY)

        assertEquals(
            listOf("Now" to 30, "Yesterday" to 29, "Last hour" to 1, "Expired" to 0),
            state.notebooks?.map { it.title to it.daysLeft },
        )
    }

    @Test
    fun `a restored notebook goes back to the library`() {
        val id = add("Maths", deletedAt = now)
        add("Physics", deletedAt = now - 1)
        assertEquals(listOf("Maths", "Physics"), titles)

        viewModel.restoreNotebook(id)

        assertEquals(listOf("Physics"), titles)
        assertNull(repository.allNotebooks.value.single { it.id == id }.deletedAt)
    }

    @Test
    fun `emptying the trash purges it`() {
        add("Maths", deletedAt = now)

        viewModel.emptyTrash()

        assertEquals(emptyList<String>(), titles)
    }

    @Test
    fun `a failed action is reported and changes nothing`() {
        val id = add("Maths", deletedAt = now)
        assertEquals(listOf("Maths"), titles)
        repository.failure = IOException("disk full")

        val actions =
            mapOf(
                TrashError.RESTORE to { viewModel.restoreNotebook(id) },
                TrashError.EMPTY to { viewModel.emptyTrash() },
            )
        actions.forEach { (error, action) ->
            action()

            assertEquals(error, state.error)
            assertEquals(listOf("Maths"), titles)
            viewModel.onErrorShown()
            assertNull(state.error)
        }
    }

    @Test
    fun `a trash that cannot be read can be loaded again`() {
        repository.failure = IOException("unreadable")
        assertTrue(state.loadFailed)

        repository.failure = null
        viewModel.load()

        assertFalse(state.loadFailed)
        assertEquals(emptyList<String>(), titles)
    }

    private fun add(title: String, deletedAt: Long?): UUID {
        val notebook =
            Notebook(
                id = UUID.randomUUID(),
                title = title,
                defaultFormat = PageFormat.A4,
                defaultOrientation = PageOrientation.PORTRAIT,
                defaultBackground = PageBackground.BLANK,
                createdAt = 0,
                updatedAt = 0,
                deletedAt = deletedAt,
                deviceId = UUID.randomUUID(),
            )
        repository.allNotebooks.update { it + notebook }
        return notebook.id
    }

    private inner class FakeTrashPurge : TrashPurge {
        override suspend fun emptyTrash() {
            repository.failure?.let { throw it }
            repository.allNotebooks.update { all -> all.filter { it.deletedAt == null } }
        }

        override suspend fun purgeExpired() = error("Only called at app start")

        override suspend fun purgeNotebook(id: UUID) = error("Only called by a merge")
    }
}
