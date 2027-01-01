package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.AutoBackupResult
import com.anvret.androidnotes.data.AutoBackupRun
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupRepository
import com.anvret.androidnotes.data.FakeAutoBackupRepository
import com.anvret.androidnotes.data.MemoryPreferences
import com.anvret.androidnotes.data.SavedBackup
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.strokes.DEVICE_ID
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.stroke
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val DAY = 24 * 60 * 60 * 1_000L

/** Midnight in UTC, the zone of these tests. */
private const val FIRST_DAY = 20_000 * DAY

class AutoBackupTest {
    @get:Rule val folder = TemporaryFolder()

    private val storage = MemoryBackupStorage()
    private val backups = MemoryFolder("Backups")
    private val settings = FakeAutoBackupRepository()

    @Test
    fun `without a folder or turned off, nothing runs`() = runTest {
        val app = app()
        assertEquals(AutoBackupOutcome.NO_FOLDER, app.auto.run())

        app.chooseFolder()
        settings.setEnabled(false)
        assertEquals(AutoBackupOutcome.OFF, app.auto.run())

        assertTrue(backups.files.isEmpty())
        assertNull(settings.saved.value.lastRun)
    }

    @Test
    fun `a backup is made at most once a day, and only if something changed`() = runTest {
        val app = app()
        app.chooseFolder()
        app.device.now = FIRST_DAY + 3 * HOUR

        assertEquals(AutoBackupOutcome.DONE, app.auto.run())
        val made = backups.files.keys.single()
        assertTrue(made, made.startsWith("AndroidNotes auto "))
        assertEquals(
            AutoBackupRun(FIRST_DAY + 3 * HOUR, AutoBackupResult.DONE),
            settings.saved.value.lastRun,
        )

        app.change("first day")
        app.device.now = FIRST_DAY + 23 * HOUR
        assertEquals(AutoBackupOutcome.ALREADY_TODAY, app.auto.run())
        app.device.now = FIRST_DAY + DAY + HOUR
        assertEquals(AutoBackupOutcome.DONE, app.auto.run())
        app.device.now += HOUR
        app.change("second day")
        app.device.now = FIRST_DAY + 2 * DAY + HOUR
        assertEquals(AutoBackupOutcome.DONE, app.auto.run())

        app.device.now = FIRST_DAY + 3 * DAY + HOUR
        assertEquals(AutoBackupOutcome.UNCHANGED, app.auto.run())
        assertEquals(3, backups.files.size)
        assertEquals(FIRST_DAY + 2 * DAY + HOUR, settings.saved.value.lastRun?.at)
    }

    @Test
    fun `a backup made by hand since the last change makes the automatic one useless`() = runTest {
        val app = app()
        app.chooseFolder()
        app.repository.backUp(isAutomatic = false)

        assertEquals(AutoBackupOutcome.UNCHANGED, app.auto.run())
    }

    @Test
    fun `a failed run does not count for the day`() = runTest {
        val app = app()
        app.chooseFolder()
        backups.isGone = true
        app.device.now = FIRST_DAY + HOUR
        assertEquals(AutoBackupOutcome.FAILED, app.auto.run())
        assertEquals(
            AutoBackupRun(FIRST_DAY + HOUR, AutoBackupResult.FAILED, BackupError.FOLDER_MISSING),
            settings.saved.value.lastRun,
        )

        backups.isGone = false
        app.device.now = FIRST_DAY + 2 * HOUR
        assertEquals(AutoBackupOutcome.DONE, app.auto.run())
    }

    @Test
    fun `a run that is stopped is shown as not ended, and does not count for the day`() = runTest {
        val app = app()
        app.chooseFolder()
        app.device.now = FIRST_DAY + HOUR
        lateinit var run: Job
        // Android stops the work during the backup.
        backups.onChange = { run.cancel() }
        run = launch { app.auto.run() }
        run.join()

        assertEquals(
            AutoBackupRun(FIRST_DAY + HOUR, AutoBackupResult.STARTED),
            settings.saved.value.lastRun,
        )
        assertTrue(backups.files.isEmpty())
        backups.onChange = {}
        assertEquals(AutoBackupOutcome.DONE, app.auto.run())
    }

    @Test
    fun `the last 3 automatic backups of this device are kept, the others never deleted`() =
        runTest {
            val app = app()
            app.chooseFolder()
            // Made by hand, before any automatic one.
            app.device.now = FIRST_DAY - DAY
            app.repository.backUp(isAutomatic = false)
            // Another device that writes in the same folder.
            app.device.deviceId = UUID(1, 2)
            app.device.now = FIRST_DAY - DAY + HOUR
            app.repository.backUp(isAutomatic = true)
            app.device.deviceId = DEVICE_ID

            val automatic = app.runDays(5)

            assertEquals(
                automatic.takeLast(3).toSet() + app.manual() + app.fromOtherDevices(),
                backups.files.keys,
            )
            assertEquals(1, app.manual().size)
            assertEquals(1, app.fromOtherDevices().size)
        }

    @Test
    fun `a copy of an automatic backup made by the user is never deleted`() = runTest {
        val app = app()
        app.chooseFolder()
        val first = app.runDays(1).single()
        val copy = first.replace(".zip", " - Copie.zip")
        backups.files[copy] = backups.files.getValue(first)

        val last = app.runDays(4)

        assertEquals(last.takeLast(3).toSet() + copy, backups.files.keys)
        // Only those still in the folder are remembered.
        assertEquals(last.takeLast(3).toSet(), settings.saved.value.ownBackups.keys)
    }

    @Test
    fun `an old backup stays when the new one fails its check`() = runTest {
        val app = app()
        app.chooseFolder()
        val before = app.runDays(3).toSet()

        backups.changeContent = { it.copyOf(it.size - 1) }
        app.change("new")
        app.device.now += DAY
        assertEquals(AutoBackupOutcome.FAILED, app.auto.run())

        assertEquals(BackupError.CHECK_FAILED, settings.saved.value.lastRun?.error)
        assertEquals(before, backups.files.keys)
    }

    @Test
    fun `nothing is deleted after an incomplete backup`() = runTest {
        val app = app()
        app.chooseFolder()
        val before = app.runDays(3).toSet()

        app.device.files.unreadable = setOf(app.device.pageFile(PAGE))
        app.change("new")
        app.device.now += DAY
        assertEquals(AutoBackupOutcome.INCOMPLETE, app.auto.run())

        assertEquals(AutoBackupResult.INCOMPLETE, settings.saved.value.lastRun?.result)
        assertEquals(4, backups.files.size)
        assertTrue(backups.files.keys.containsAll(before))
        // Once the ink can be read again, the next one after a change is complete, and the
        // incomplete one and the oldest go.
        app.device.files.unreadable = emptySet()
        app.change("newer")
        app.device.now += DAY
        assertEquals(AutoBackupOutcome.DONE, app.auto.run())
        assertEquals(3, backups.files.size)
    }

    @Test
    fun `a page that stays unreadable leaves one incomplete backup, made only after a change`() =
        runTest {
            val app = app()
            app.chooseFolder()
            val complete = app.runDays(3).toSet()
            app.device.files.unreadable = setOf(app.device.pageFile(PAGE))

            var newest = ""
            repeat(4) { day ->
                app.change("day $day")
                app.device.now += DAY
                assertEquals(AutoBackupOutcome.INCOMPLETE, app.auto.run())
                newest = backups.files.keys.last()
                // Nothing changed since: the same incomplete backup is not made again.
                app.device.now += DAY
                assertEquals(AutoBackupOutcome.UNCHANGED, app.auto.run())
            }

            assertEquals(complete + newest, backups.files.keys)
        }

    @Test
    fun `an app without any notebook never pushes the good backups out`() = runTest {
        val app = app()
        app.chooseFolder()
        val before = app.runDays(3).toSet()

        app.device.dao.notebooks.clear()
        app.device.dao.pages.value = emptyMap()
        app.device.now += DAY
        assertEquals(AutoBackupOutcome.NOTHING_TO_SAVE, app.auto.run())

        assertEquals(before, backups.files.keys)
        assertEquals(AutoBackupResult.DONE, settings.saved.value.lastRun?.result)
    }

    @Test
    fun `a damaged automatic backup does not count among the 3`() = runTest {
        val app = app()
        app.chooseFolder()
        val (oldest, middle, newest) = app.runDays(3)
        // Cut, as a copy in a folder that cannot rename can leave it.
        backups.files[newest] = backups.files.getValue(newest).let { it.copyOf(it.size / 2) }

        val fourth = app.runDays(1).single()
        assertEquals(setOf(oldest, middle, newest, fourth), backups.files.keys)

        val fifth = app.runDays(1).single()
        // Still restorable: the fifth, the fourth and the middle one.
        assertEquals(setOf(middle, newest, fourth, fifth), backups.files.keys)
    }

    @Test
    fun `a folder that cannot be listed after the backup deletes nothing`() = runTest {
        val app = app()
        app.chooseFolder()
        app.runDays(3)
        val failing =
            object : BackupRepository by app.repository {
                override suspend fun deleteAutomaticBackups(
                    choose: suspend (List<SavedBackup>) -> List<SavedBackup>,
                ) = throw BackupException(BackupError.FOLDER_MISSING)
            }
        val auto = AutoBackup(failing, settings, { app.device.now }, { ZoneOffset.UTC })
        app.change("new")
        app.device.now += DAY

        assertEquals(AutoBackupOutcome.DONE, auto.run())
        assertEquals(4, backups.files.size)
    }

    @Test
    fun `the settings that cannot be read stop the run`() = runTest {
        val app = app()
        app.chooseFolder()
        settings.readFailure = IOException("disk")
        try {
            app.auto.run()
            fail()
        } catch (_: IOException) {}
        assertTrue(backups.files.isEmpty())
    }

    // The choice of the backups to delete, alone.

    @Test
    fun `only the automatic backups of this device older than the 3 newest are deleted`() =
        runTest {
            val list =
                listOf(
                    saved("a", 9),
                    saved("manual", 8, isAutomatic = false),
                    saved("other", 7, isFromThisDevice = false),
                    saved("b", 6),
                    saved("c", 5),
                    saved("d", 4),
                    saved("new", 10),
                )
            val checked = mutableListOf<String>()

            val deleted =
                toDelete(list.shuffled()) {
                    checked += it.fileName
                    true
                }

            assertEquals(listOf("c", "d"), deleted)
            // The new one is checked already; those beyond the 3 are not read.
            assertEquals(listOf("a", "b"), checked)
        }

    @Test
    fun `nothing is deleted if the new backup is not in the folder`() = runTest {
        val list = List(5) { saved("$it", it.toLong()) }

        assertEquals(emptyList<String>(), toDelete(list))
    }

    @Test
    fun `a backup that cannot be read now stops the choice`() = runTest {
        val list = List(5) { saved("$it", it.toLong()) } + saved("new", 10)
        try {
            toDelete(list) { throw BackupException(BackupError.STORAGE) }
            fail()
        } catch (_: IOException) {}
    }

    @Test
    fun `a new backup older than the others, by the clock, is kept all the same`() = runTest {
        val list = List(4) { saved("$it", 10L + it) } + saved("new", 1)

        assertEquals(listOf("1", "0"), toDelete(list))
    }

    @Test
    fun `incomplete backups never make the complete ones go`() = runTest {
        // Complete ones with a page, then two incomplete ones that lost it, then the page deleted.
        val list =
            listOf(
                saved("g1", 1),
                saved("g2", 2),
                saved("g3", 3),
                saved("i4", 4),
                saved("i5", 5),
                saved("new", 6),
            )

        assertEquals(listOf("i5", "i4", "g1"), toDelete(list, incomplete = setOf("i4", "i5")))
    }

    @Test
    fun `after an incomplete backup only the older incomplete ones go`() = runTest {
        val list =
            listOf(
                saved("g1", 1),
                saved("g2", 2),
                saved("g3", 3),
                saved("g4", 4),
                saved("i5", 5),
                saved("i6", 6),
                saved("new", 7),
            )

        val deleted = toDelete(list, incomplete = setOf("i5", "i6", "new"))

        assertEquals(listOf("i6", "i5"), deleted)
        // Day after day, a page that stays unreadable leaves one incomplete backup at most.
        val next = list - saved("i5", 5) - saved("i6", 6) + saved("next", 8)
        assertEquals(listOf("new"), toDelete(next, incomplete = setOf("new", "next"), new = "next"))
    }

    @Test
    fun `an incomplete backup goes once a complete one is newer, even with fewer than 3`() =
        runTest {
            val list = listOf(saved("g1", 1), saved("i2", 2), saved("new", 3))

            assertEquals(listOf("i2"), toDelete(list, incomplete = setOf("i2")))
        }

    @Test
    fun `a backup that the app did not make here is never deleted`() = runTest {
        // A copy made by the user has the header of the backup it copies.
        val list =
            List(4) { saved("$it", it.toLong()) } +
                saved("AndroidNotes auto copy.zip", 0) +
                saved("new", 10)

        assertEquals(
            listOf("1", "0"),
            toDelete(list, notOwn = setOf("AndroidNotes auto copy.zip")),
        )
    }

    @Test
    fun `a backup dated after now is neither counted nor deleted`() = runTest {
        val list =
            List(3) { saved("$it", 1L + it) } +
                saved("future1", 1_000) +
                saved("future2", 2_000) +
                saved("new", 10)

        assertEquals(listOf("0"), toDelete(list))
    }

    @Test
    fun `the work is scheduled while it is on and has a folder`() = runTest {
        val state = MutableStateFlow(AutoBackupState())
        val hasFolder = MutableStateFlow(false)
        val calls = mutableListOf<String>()
        val scheduler =
            object : AutoBackupScheduler {
                override fun schedule() {
                    calls += "schedule"
                }

                override fun cancel() {
                    calls += "cancel"
                }
            }
        val job = launch { followAutoBackup(state, hasFolder, scheduler) }
        runCurrent()
        hasFolder.value = true
        runCurrent()
        // Another value that changes nothing here.
        state.value = AutoBackupState(wasFolderOffered = true)
        runCurrent()
        state.value = AutoBackupState(isEnabled = false)
        runCurrent()
        job.cancel()

        assertEquals(listOf("cancel", "schedule", "cancel"), calls)
    }

    /**
     * The names that [automaticBackupsToDelete] returns, all the automatic backups of the list
     * being own, complete unless [incomplete], at the time 100.
     */
    private suspend fun toDelete(
        list: List<SavedBackup>,
        incomplete: Set<String> = emptySet(),
        notOwn: Set<String> = emptySet(),
        new: String = "new",
        isRestorable: suspend (SavedBackup) -> Boolean = { true },
    ): List<String> {
        val own =
            list
                .filter { it.isAutomatic && it.fileName !in notOwn }
                .associate { it.fileName to (it.fileName !in incomplete) }
        return automaticBackupsToDelete(list, own, new, now = 100, isRestorable).map {
            it.fileName
        }
    }

    private fun saved(
        name: String,
        createdAt: Long,
        isAutomatic: Boolean = true,
        isFromThisDevice: Boolean = true,
    ) = SavedBackup("uri:$name", name, createdAt, isAutomatic, isFromThisDevice)

    private inner class App(val device: TestDevice, scope: TestScope) {
        val repository =
            FolderBackupRepository(
                BackupStore(MemoryPreferences()),
                storage,
                device.app.creator,
                device.app.restorer,
                scope.backgroundScope,
                StandardTestDispatcher(scope.testScheduler),
            )

        val auto = AutoBackup(repository, settings, now = { device.now }, zone = { ZoneOffset.UTC })

        suspend fun chooseFolder() {
            storage.folders["uri"] = backups
            repository.chooseFolder("uri")
        }

        /** Changes the title of the notebook. */
        fun change(title: String) {
            device.dao.notebooks.computeIfPresent(NOTEBOOK.id) { _, row -> row.copy(title = title) }
        }

        /** One automatic backup a day, with a change each time. Returns their names. */
        suspend fun runDays(count: Int): List<String> =
            List(count) { day ->
                change("day ${device.now} $day")
                device.now += DAY
                assertEquals(AutoBackupOutcome.DONE, auto.run())
                val name = backups.files.keys.last()
                assertTrue(name, name.startsWith("AndroidNotes auto "))
                name
            }

        suspend fun manual() =
            repository.backups().filter { !it.isAutomatic }.map { it.fileName }.toSet()

        suspend fun fromOtherDevices() =
            repository.backups().filter { !it.isFromThisDevice }.map { it.fileName }.toSet()
    }

    private suspend fun TestScope.app(): App {
        val device = TestDevice(this, File(folder.root, "device"))
        device.now = FIRST_DAY
        device.put(notebook(NOTEBOOK, stroke(0)))
        return App(device, this)
    }
}

private const val HOUR = 60 * 60 * 1_000L
