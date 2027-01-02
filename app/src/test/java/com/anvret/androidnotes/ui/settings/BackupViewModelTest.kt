package com.anvret.androidnotes.ui.settings

import com.anvret.androidnotes.MainDispatcherRule
import com.anvret.androidnotes.data.AutoBackupResult
import com.anvret.androidnotes.data.AutoBackupRun
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupReport
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.BackupTask
import com.anvret.androidnotes.data.FakeAutoBackupRepository
import com.anvret.androidnotes.data.FakeBackupRepository
import com.anvret.androidnotes.data.InterruptedRestore
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackupViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val repository = FakeBackupRepository()
    private val autoBackups = FakeAutoBackupRepository()
    private val viewModel by lazy { BackupViewModel(repository, autoBackups) }

    private val state
        get() = viewModel.uiState.value

    @Test
    fun `a backup needs a folder that is there, and nothing else running`() {
        assertFalse(state.canBackUp)

        viewModel.chooseFolder("Backups")
        assertEquals("Backups", state.status?.folderName)
        assertTrue(state.canBackUp)

        viewModel.startBackup()
        assertTrue(state.isRunning)
        assertFalse(state.canBackUp)

        repository.task.value = BackupTask.BackedUp(BackupReport("a.zip", 1))
        assertTrue(state.canBackUp)
        repository.saved.value = BackupStatus("Backups", isFolderMissing = true)
        assertFalse(state.canBackUp)
    }

    @Test
    fun `a backup started before the screen is shown again, until its result is read`() {
        repository.startBackup()
        assertTrue(state.isRunning)

        val result = BackupTask.BackedUp(BackupReport("a.zip", 1))
        repository.task.value = result
        assertEquals(result, state.task)

        viewModel.dismissResult()
        assertNull(state.task)
    }

    @Test
    fun `a folder that cannot be kept is reported`() {
        assertEquals(BackupStatus(), state.status)
        repository.failure = IOException("refused")

        viewModel.chooseFolder("Backups")

        assertTrue(state.folderFailed)
        assertNull(state.status?.folderName)
        viewModel.onErrorShown()
        assertFalse(state.folderFailed)
    }

    @Test
    fun `the automatic backup is shown with its last run, and can be turned off`() {
        val run = AutoBackupRun(5, AutoBackupResult.INCOMPLETE)
        autoBackups.saved.value = AutoBackupState(lastRun = run)
        assertEquals(run, state.autoBackup?.lastRun)

        viewModel.setAutoBackupEnabled(false)

        assertEquals(false, autoBackups.saved.value.isEnabled)
        assertEquals(false, state.autoBackup?.isEnabled)
    }

    @Test
    fun `an automatic backup setting that cannot be saved is reported`() {
        autoBackups.writeFailure = IOException("disk")

        viewModel.setAutoBackupEnabled(false)

        assertTrue(state.settingFailed)
        assertEquals(true, state.autoBackup?.isEnabled)
        viewModel.onErrorShown()
        assertFalse(state.settingFailed)
    }

    @Test
    fun `an automatic backup state that cannot be read can be loaded again`() {
        autoBackups.readFailure = IOException("unreadable")
        assertTrue(state.loadFailed)

        autoBackups.readFailure = null
        viewModel.load()

        assertEquals(AutoBackupState(), state.autoBackup)
    }

    @Test
    fun `an interrupted restore is resumed from its file, or forgotten alone`() {
        val first = InterruptedRestore("u", "a.zip")
        val second = InterruptedRestore("v", "b.zip")
        repository.saved.value = BackupStatus(interruptedRestores = listOf(first, second))

        viewModel.resumeRestore(second)
        assertEquals(listOf("v"), repository.restoredUris)

        viewModel.forgetInterruptedRestore(first)
        assertEquals(listOf(second), state.status?.interruptedRestores)
    }

    @Test
    fun `a state that cannot be read can be loaded again`() {
        repository.failure = IOException("unreadable")
        assertTrue(state.loadFailed)

        repository.failure = null
        viewModel.load()

        assertEquals(BackupUiState(BackupStatus(), AutoBackupState()), state)
    }

    @Test
    fun `the notes of several notebooks are grouped, what is missing first`() {
        val notes =
            listOf(
                BackupNote(BackupNoteKind.BACK_AS_COPY, "Maths"),
                BackupNote(BackupNoteKind.MISSING_ASSETS, "Maths", 2),
                BackupNote(BackupNoteKind.MISSING_ASSETS, "", 1),
            )
        val expected =
            listOf(
                BackupNoteGroup(BackupNoteKind.MISSING_ASSETS, 3, listOf("Maths", "")),
                BackupNoteGroup(BackupNoteKind.BACK_AS_COPY, 1, listOf("Maths")),
            )
        assertEquals(expected, notes.grouped())
    }
}
