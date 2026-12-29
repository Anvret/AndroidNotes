package com.anvret.androidnotes.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeviceIdStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    @Test
    fun `the next launch reads the same ID`() {
        val first = launchApp { it.get() }
        val second = launchApp { it.get() }

        assertEquals(first, second)
    }

    @Test
    fun `concurrent first calls get the same ID`() {
        val ids = launchApp { store -> List(20) { async { store.get() } }.awaitAll() }

        assertEquals(1, ids.toSet().size)
    }

    @Test
    fun `an ID that cannot be saved is not returned`() {
        // A file where the parent folder should be.
        val blocked = File(folder.newFile("blocked"), "settings.preferences_pb")

        assertThrows(IOException::class.java) { launchApp(blocked) { it.get() } }
    }

    /** Runs [block] with a new DataStore on the file, closed at the end. */
    private fun <T> launchApp(
        target: File = file,
        block: suspend CoroutineScope.(DeviceIdStore) -> T,
    ): T = runBlocking {
        val job = Job()
        val dataStore = openPreferences(CoroutineScope(Dispatchers.IO + job)) { target }
        try {
            block(DeviceIdStore(dataStore))
        } finally {
            job.cancelAndJoin()
        }
    }
}
