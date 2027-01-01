package com.anvret.androidnotes.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DataStoreAutoBackupRepositoryTest {
    private val preferences = MemoryPreferences()
    private val repository = DataStoreAutoBackupRepository(preferences)

    @Test
    fun `it is on by default, never offered and never run`() = runTest {
        assertEquals(AutoBackupState(), repository.state.first())
    }

    @Test
    fun `every value is read back`() = runTest {
        repository.setEnabled(false)
        repository.setFolderOffered()
        val failed = AutoBackupRun(5, AutoBackupResult.FAILED, BackupError.FULL)
        repository.saveLastRun(failed)

        assertEquals(
            AutoBackupState(isEnabled = false, wasFolderOffered = true, lastRun = failed),
            DataStoreAutoBackupRepository(preferences).state.first(),
        )
    }

    @Test
    fun `own backups are remembered with their state, until they are gone`() = runTest {
        repository.addOwnBackup("a b.zip", isComplete = true)
        repository.addOwnBackup("c.zip", isComplete = false)
        assertEquals(
            mapOf("a b.zip" to true, "c.zip" to false),
            DataStoreAutoBackupRepository(preferences).state.first().ownBackups,
        )

        repository.keepOwnBackups(setOf("c.zip", "other.zip"))
        assertEquals(mapOf("c.zip" to false), repository.state.first().ownBackups)
        repository.keepOwnBackups(emptySet())
        assertEquals(emptyMap<String, Boolean>(), repository.state.first().ownBackups)
    }

    @Test
    fun `a run that did not end is read back, and the last run can be forgotten`() = runTest {
        repository.saveLastRun(AutoBackupRun(5, AutoBackupResult.STARTED))
        assertEquals(
            AutoBackupRun(5, AutoBackupResult.STARTED),
            DataStoreAutoBackupRepository(preferences).state.first().lastRun,
        )

        repository.saveLastRun(null)
        assertEquals(AutoBackupState(), repository.state.first())
    }

    @Test
    fun `a run without error forgets the error of the one before`() = runTest {
        repository.saveLastRun(AutoBackupRun(5, AutoBackupResult.FAILED, BackupError.FULL))
        repository.saveLastRun(AutoBackupRun(9, AutoBackupResult.DONE))

        assertEquals(AutoBackupRun(9, AutoBackupResult.DONE), repository.state.first().lastRun)
    }

    @Test
    fun `an unknown result is read as no run, an unknown error as none`() = runTest {
        repository.saveLastRun(AutoBackupRun(5, AutoBackupResult.FAILED, BackupError.FULL))
        preferences.edit { it[stringPreferencesKey("autoBackupLastError")] = "LATER" }
        assertEquals(
            AutoBackupRun(5, AutoBackupResult.FAILED),
            repository.state.first().lastRun,
        )

        preferences.edit { it[stringPreferencesKey("autoBackupLastResult")] = "LATER" }
        assertEquals(null, repository.state.first().lastRun)
    }
}
