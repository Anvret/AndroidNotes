package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupStatus
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.BackupTask
import com.anvret.androidnotes.data.BackupTask.Kind
import com.anvret.androidnotes.data.InterruptedRestore
import com.anvret.androidnotes.data.LastBackup
import com.anvret.androidnotes.data.MemoryPreferences
import com.anvret.androidnotes.data.SavedBackup
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.strokes.DEVICE_ID
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.stroke
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderBackupRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = MemoryBackupStorage()
    private val backups = MemoryFolder("Backups")
    private val preferences = MemoryPreferences()

    @Test
    fun `without a folder there is no backup`() = runTest {
        val repository = repository(device())
        assertEquals(BackupStatus(), repository.status.first())

        repository.startBackup()
        repository.awaitEnd()

        assertEquals(
            BackupTask.Failed(Kind.BACKUP, BackupError.FOLDER_MISSING),
            repository.task.value,
        )
    }

    @Test
    fun `a backup is made in the chosen folder, and remembered after a restart`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")

        repository.startBackup()
        assertEquals(BackupTask.Running(Kind.BACKUP), repository.task.value)
        // Ignored: one at a time.
        repository.startRestore("other")
        repository.awaitEnd()

        val name = backups.files.keys.single()
        val report = (repository.task.value as BackupTask.BackedUp).report
        assertEquals(name, report.fileName)
        val expected = BackupStatus("Backups", false, LastBackup(device.now, name, false))
        assertEquals(expected, repository(device).status.first())
        repository.dismissTask()
        assertNull(repository.task.value)
    }

    @Test
    fun `a folder that is gone is told, and works again once it is chosen again`() = runTest {
        val repository = repository(device())
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        backups.onChange = { backups.isGone = true }

        repository.startBackup()
        repository.awaitEnd()

        assertEquals(
            BackupTask.Failed(Kind.BACKUP, BackupError.FOLDER_MISSING),
            repository.task.value,
        )
        assertEquals(BackupStatus("Backups", isFolderMissing = true), repository.status.first())

        storage.folders["new"] = MemoryFolder("New")
        repository.chooseFolder("new")
        assertEquals(BackupStatus("New"), repository.status.first())
        assertEquals(setOf("new"), storage.keptFolders)
        repository.backUp(isAutomatic = false)
    }

    @Test
    fun `a folder that Android refuses does not replace the one of now`() = runTest {
        val repository = repository(device())
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        try {
            repository.chooseFolder("unknown")
            fail()
        } catch (e: BackupException) {
            assertEquals(BackupError.FOLDER_MISSING, e.error)
        }
        assertEquals("Backups", repository.status.first().folderName)
        assertTrue("uri" in storage.keptFolders)
    }

    @Test
    fun `an interrupted restore is remembered until it ends or is forgotten`() = runTest {
        val from = device("from")
        from.backUp(backups)
        storage.folders["uri"] = backups
        val uri = backups.list().single().uri
        val interrupted = InterruptedRestore(uri, backups.files.keys.single())
        val device = TestDevice(this, File(folder.root, "to"))

        // Refused before anything changes: nothing to remember.
        val whole = backups.files.getValue(interrupted.fileName)
        backups.files[interrupted.fileName] = whole.copyOf(whole.size / 2)
        val repository = repository(device)
        repository.startRestore(uri)
        repository.awaitEnd()
        assertEquals(BackupTask.Failed(Kind.RESTORE, BackupError.DAMAGED), repository.task.value)
        assertEquals(emptyList<InterruptedRestore>(), repository.status.first().interruptedRestores)
        assertTrue(device.content().isEmpty())
        assertTrue(storage.keptFiles.isEmpty())
        backups.files[interrupted.fileName] = whole

        // The disk is full after the first write.
        device.failure = "No space left on device"
        device.failFrom = device.steps + 1
        repository.startRestore(uri)
        repository.awaitEnd()
        assertEquals(
            BackupTask.Failed(Kind.RESTORE, BackupError.FULL, isPartial = true),
            repository.task.value,
        )
        device.restart()
        val restarted = repository(device)
        assertEquals(listOf(interrupted), restarted.status.first().interruptedRestores)
        assertEquals(setOf(uri), storage.keptFiles)

        restarted.startRestore(uri)
        restarted.awaitEnd()
        assertTrue(restarted.task.value is BackupTask.Restored)
        assertEquals(emptyList<InterruptedRestore>(), restarted.status.first().interruptedRestores)
        assertTrue(storage.keptFiles.isEmpty())
        assertEquals(from.content(), device.content())
    }

    @Test
    fun `a cancelled restore says what it did, and a cancelled backup nothing`() = runTest {
        val from = device("from")
        from.backUp(backups)
        storage.folders["uri"] = backups
        val uri = backups.list().single().uri
        val device = TestDevice(this, File(folder.root, "to"))
        val repository = repository(device)

        for (step in listOf(BackupStep.CHECKING, BackupStep.RESTORING_PAGES)) {
            // At once: the steps follow each other without a pause.
            val watching =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    repository.task.first { (it as? BackupTask.Running)?.progress?.step == step }
                    repository.cancel()
                    val running = repository.task.value as BackupTask.Running
                    assertTrue(running.isCancelling)
                }
            repository.startRestore(uri)
            watching.join()
            repository.awaitEnd()
            val isPartial = step == BackupStep.RESTORING_PAGES
            assertEquals(
                if (isPartial) BackupTask.RestoreCancelled else null,
                repository.task.value,
            )
            val remembered = repository.status.first().interruptedRestores
            assertEquals(isPartial, remembered.isNotEmpty())
        }
        repository.forgetInterruptedRestore(repository.status.first().interruptedRestores.single())
        assertEquals(emptyList<InterruptedRestore>(), repository.status.first().interruptedRestores)
        assertTrue(storage.keptFiles.isEmpty())

        repository.dismissTask()
        repository.chooseFolder("uri")
        repository.startBackup()
        repository.cancel()
        // Too early: the first one has not stopped yet.
        repository.startBackup()
        repository.awaitEnd()
        assertNull(repository.task.value)
        assertEquals(1, backups.files.size)
    }

    @Test
    fun `each interrupted restore stays until its own file is restored to the end`() = runTest {
        val from = device("from")
        from.backUp(backups)
        from.now += 5_000
        from.app.strokes.save(PAGE, StrokeEdit(listOf(stroke(1))))
        from.backUp(backups)
        storage.folders["uri"] = backups
        val (older, newer) = backups.list().sortedBy { it.name }
        val device = TestDevice(this, File(folder.root, "to"))
        suspend fun interruptedOf(repository: FolderBackupRepository) =
            repository.status.map { status -> status.interruptedRestores.map { it.uri } }.first()

        // Both stopped by a full disk after their first write.
        var repository = repository(device)
        for (file in listOf(older, newer)) {
            device.failure = "No space left on device"
            device.failFrom = device.steps + 1
            repository.startRestore(file.uri)
            repository.awaitEnd()
            device.restart()
            repository = repository(device)
        }
        assertEquals(listOf(older.uri, newer.uri), interruptedOf(repository))

        // Its file is damaged now: nothing more changes, but what it did stays.
        val olderBytes = backups.files.getValue(older.name)
        backups.files[older.name] = olderBytes.copyOf(olderBytes.size / 2)
        repository.startRestore(older.uri)
        repository.awaitEnd()
        assertEquals(
            BackupTask.Failed(Kind.RESTORE, BackupError.DAMAGED, wasResumed = true),
            repository.task.value,
        )
        assertEquals(listOf(older.uri, newer.uri), interruptedOf(repository))

        repository.startRestore(newer.uri)
        repository.awaitEnd()
        assertTrue(repository.task.value is BackupTask.Restored)
        assertEquals(listOf(older.uri), interruptedOf(repository))
        assertEquals(setOf(older.uri), storage.keptFiles)

        // Another backup in its place: it is restored, and that ends it.
        backups.files[older.name] = backups.files.getValue(newer.name)
        repository.startRestore(older.uri)
        repository.awaitEnd()
        assertTrue(repository.task.value is BackupTask.Restored)
        assertEquals(emptyList<String>(), interruptedOf(repository))
        assertTrue(storage.keptFiles.isEmpty())
        assertEquals(from.content(), device.content())
    }

    // For the automatic backup.

    @Test
    fun `a change since the last backup is known, after a restart too`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        assertTrue(repository.hasChangedSinceLastBackup())

        repository.backUp(isAutomatic = true)
        assertNull(repository.task.value)
        assertFalse(repository.hasChangedSinceLastBackup())
        assertFalse(repository(device).hasChangedSinceLastBackup())

        // Written while the next backup runs, after its page was read.
        device.afterRead = {
            device.app.strokes.save(PAGE, StrokeEdit(listOf(stroke(1))))
            device.afterRead = {}
        }
        repository.backUp(isAutomatic = true)
        runCurrent()
        assertTrue(repository.hasChangedSinceLastBackup())

        // Another folder has nothing yet.
        repository.backUp(isAutomatic = true)
        assertFalse(repository.hasChangedSinceLastBackup())
        storage.folders["new"] = MemoryFolder("New")
        repository.chooseFolder("new")
        assertTrue(repository.hasChangedSinceLastBackup())
    }

    @Test
    fun `a last backup that was deleted from the folder does not count any more`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        val first = repository.status.first().lastBackup
        device.now += 5_000
        val second = repository.backUp(isAutomatic = false).fileName
        assertEquals(second, repository.status.first().lastBackup?.fileName)
        assertFalse(repository.hasChangedSinceLastBackup())

        backups.files.remove(second)
        assertEquals(first, repository.status.first().lastBackup)
        assertTrue(repository.hasChangedSinceLastBackup())
        backups.files.clear()
        assertNull(repository.status.first().lastBackup)
    }

    @Test
    fun `the backups made before a reinstall are found in their folder`() = runTest {
        val before = device("before")
        before.now = 40_000
        before.backUp(backups)
        before.now = 90_000
        before.backUp(backups)
        backups.files["AndroidNotes 2099.zip"] = byteArrayOf(1)
        // A newer one still being checked, numbered by the folder: not a backup yet.
        before.now = 120_000
        val checking = BackupNames.temporary(BackupNames.backup(before.now, isAutomatic = false))
        backups.files[checking.replace(".zip.tmp", ".zip (1).tmp")] = before.backUp()
        storage.folders["uri"] = backups

        val repository = repository(TestDevice(this, File(folder.root, "after")))
        repository.chooseFolder("uri")

        assertEquals(90_000L, repository.status.first().lastBackup?.at)
        // Nothing says that they have what is on this device now.
        assertTrue(repository.hasChangedSinceLastBackup())
    }

    @Test
    fun `after an incomplete backup, another one is never useless`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        assertFalse(repository.hasChangedSinceLastBackup())

        device.files.unreadable = setOf(device.pageFile(PAGE))
        assertFalse(repository.backUp(isAutomatic = true).isComplete)
        assertTrue(repository.hasChangedSinceLastBackup())
        // Unless the automatic backup asks whether it would be the same incomplete one.
        assertFalse(repository.hasChangedSinceLastBackup(evenIfIncomplete = true))
        device.dao.notebooks.computeIfPresent(NOTEBOOK.id) { _, row -> row.copy(title = "new") }
        assertTrue(repository.hasChangedSinceLastBackup(evenIfIncomplete = true))
    }

    @Test
    fun `only automatic backups can be deleted, whatever their name`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        device.now += 5_000
        repository.backUp(isAutomatic = false)
        backups.files["AndroidNotes photo.zip"] = byteArrayOf(1, 2)
        backups.files["other.txt"] = byteArrayOf(1, 2)

        val (manual, automatic) = repository.backups()
        assertEquals(2, repository.backups().size)
        assertEquals(listOf(false, true), listOf(manual, automatic).map { it.isAutomatic })
        assertEquals(5_000, manual.createdAt - automatic.createdAt)

        assertFailsToDelete(repository, manual)
        assertFailsToDelete(repository, manual.copy(isAutomatic = true))
        // The user put the other one in its place.
        val automaticFile = backups.files.getValue(automatic.fileName)
        backups.files[automatic.fileName] = backups.files.getValue(manual.fileName)
        assertFailsToDelete(repository, automatic)
        backups.files[automatic.fileName] = automaticFile

        assertEquals(
            setOf(automatic.fileName),
            repository.deleteAutomaticBackups { listOf(automatic) },
        )
        assertEquals(listOf(manual), repository.backups())
    }

    @Test
    fun `a backup being restored is deleted only once the restore has ended`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        val backup = repository.backups().single()

        repository.startRestore(backup.uri)
        val deleting = launch { repository.deleteAutomaticBackups { listOf(backup) } }
        repository.awaitEnd()

        assertTrue(repository.task.value is BackupTask.Restored)
        deleting.join()
        assertTrue(backups.files.isEmpty())
    }

    @Test
    fun `a backup named by an interrupted restore is never deleted`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        device.now += 5_000
        repository.backUp(isAutomatic = true)
        val (second, first) = repository.backups()
        val store = BackupStore(preferences)
        store.addInterruptedRestore(InterruptedRestore(first.uri, "picked.zip"))
        // The picker of files can give another URI for the same file.
        store.addInterruptedRestore(InterruptedRestore("content://picked", second.fileName))

        assertEquals(
            emptySet<String>(),
            repository.deleteAutomaticBackups { listOf(first, second) },
        )

        assertEquals(setOf(first.fileName, second.fileName), backups.files.keys)
    }

    @Test
    fun `a backup is restorable only if the whole file is right`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        val backup = repository.backups().single()
        assertTrue(repository.isRestorable(backup))

        val file = backups.files.getValue(backup.fileName)
        // Cut in the middle: the header is still there. The ZIP list at the end is not read.
        backups.files[backup.fileName] = file.copyOf(file.size / 2)
        assertEquals(listOf(backup), repository.backups())
        assertFalse(repository.isRestorable(backup))

        backups.files.remove(backup.fileName)
        assertFalse(repository.isRestorable(backup))

        backups.isGone = true
        try {
            repository.isRestorable(backup)
            fail()
        } catch (e: BackupException) {
            assertEquals(BackupError.FOLDER_MISSING, e.error)
        }
    }

    @Test
    fun `the backups of another device are told apart by their header`() = runTest {
        val device = device()
        val repository = repository(device)
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        repository.backUp(isAutomatic = true)
        device.deviceId = UUID(7, 7)
        device.now += 5_000
        repository.backUp(isAutomatic = true)
        device.deviceId = DEVICE_ID

        val (other, ours) = repository.backups()
        assertFalse(other.isFromThisDevice)
        assertTrue(ours.isFromThisDevice)
    }

    @Test
    fun `whether there is a folder is known without looking at it`() = runTest {
        val repository = repository(device())
        assertFalse(repository.hasFolder.first())
        storage.folders["uri"] = backups
        repository.chooseFolder("uri")
        backups.isGone = true

        assertTrue(repository.hasFolder.first())
    }

    private suspend fun assertFailsToDelete(
        repository: FolderBackupRepository,
        backup: SavedBackup,
    ) {
        val names = backups.files.keys.toSet()
        try {
            repository.deleteAutomaticBackups { listOf(backup) }
            fail()
        } catch (_: IOException) {}
        assertEquals(names, backups.files.keys)
    }

    private suspend fun FolderBackupRepository.awaitEnd() {
        task.first { it !is BackupTask.Running }
    }

    private fun TestScope.repository(device: TestDevice) =
        FolderBackupRepository(
            BackupStore(preferences),
            storage,
            device.app.creator,
            device.app.restorer,
            backgroundScope,
            StandardTestDispatcher(testScheduler),
        )

    private suspend fun TestScope.device(name: String = "device") =
        TestDevice(this, File(folder.root, name)).apply { put(notebook(NOTEBOOK, stroke(0))) }
}
