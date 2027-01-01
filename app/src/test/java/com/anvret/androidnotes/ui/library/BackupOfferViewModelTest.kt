package com.anvret.androidnotes.ui.library

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.FakeAutoBackupRepository
import com.anvret.androidnotes.data.FakeBackupRepository
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackupOfferViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val backups = FakeBackupRepository()
    private val autoBackups = FakeAutoBackupRepository()
    private val viewModel by lazy { BackupOfferViewModel(backups, autoBackups) }

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `it is offered while there is no folder and it was never offered`() {
        assertTrue(state.isShown)

        backups.saved.value = BackupStatus("Backups")
        assertFalse(state.isShown)
        backups.saved.value = BackupStatus()
        autoBackups.saved.value = AutoBackupState(wasFolderOffered = true)
        assertFalse(state.isShown)
    }

    @Test
    fun `a chosen folder is kept, and it is never offered again`() {
        viewModel.onChoose()
        assertFalse(state.isShown)

        viewModel.onPicked("uri")

        assertEquals("uri", backups.saved.value.folderName)
        assertTrue(autoBackups.saved.value.wasFolderOffered)
        assertFalse(state.isShown)
    }

    @Test
    fun `closing the picker without a folder counts as an answer`() {
        viewModel.onChoose()
        viewModel.onPicked(null)

        assertTrue(autoBackups.saved.value.wasFolderOffered)
        assertFalse(state.isShown)
    }

    @Test
    fun `later is never offered again`() {
        viewModel.onLater()

        assertTrue(autoBackups.saved.value.wasFolderOffered)
        assertFalse(state.isShown)
    }

    @Test
    fun `later that cannot be saved still hides it for now`() {
        autoBackups.writeFailure = IOException("disk")
        viewModel.onLater()

        assertFalse(autoBackups.saved.value.wasFolderOffered)
        assertFalse(state.isShown)
    }

    @Test
    fun `a folder that cannot be kept is offered again with the error`() {
        viewModel.onChoose()
        backups.failure = IOException("refused")
        viewModel.onPicked("uri")

        assertFalse(autoBackups.saved.value.wasFolderOffered)
        assertTrue(state.isShown)
        assertTrue(state.folderFailed)

        viewModel.onChoose()
        assertFalse(state.folderFailed)
    }

    @Test
    fun `settings that cannot be read offer nothing`() {
        autoBackups.readFailure = IOException("disk")

        assertFalse(state.isShown)
    }
}
