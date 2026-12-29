package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import com.anvret.androidnotes.model.ToolbarPosition
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Each test writes the file once: DataStore cannot replace a file on a Windows JVM. */
class DataStoreToolbarRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    @Test
    fun `a new installation has the default position`() {
        assertEquals(ToolbarPosition.DEFAULT, launchApp { readPosition(it) })
    }

    @Test
    fun `the next launch reads the saved position`() {
        val position = ToolbarPosition(0.25f, 0.75f)

        launchApp { DataStoreToolbarRepository(it).savePosition(position) }

        assertEquals(position, launchApp { readPosition(it) })
    }

    @Test
    fun `a position outside the window is replaced by the default one`() {
        assertEquals(ToolbarPosition.DEFAULT, launchApp { readRaw(it, x = 0.5f, y = 7f) })
    }

    @Test
    fun `a position that is not a number is replaced by the default one`() {
        assertEquals(ToolbarPosition.DEFAULT, launchApp { readRaw(it, x = Float.NaN, y = 1f) })
    }

    private suspend fun readRaw(store: DataStore<Preferences>, x: Float, y: Float) =
        store
            .edit {
                it[floatPreferencesKey("toolbarX")] = x
                it[floatPreferencesKey("toolbarY")] = y
            }
            .let { readPosition(store) }

    private suspend fun readPosition(store: DataStore<Preferences>): ToolbarPosition =
        DataStoreToolbarRepository(store).position()

    /** Runs [block] with a new DataStore on the file, closed at the end. */
    private fun <T> launchApp(block: suspend (DataStore<Preferences>) -> T): T = runBlocking {
        val job = Job()
        try {
            block(openPreferences(CoroutineScope(Dispatchers.IO + job)) { file })
        } finally {
            job.cancelAndJoin()
        }
    }
}
