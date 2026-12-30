package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PdfStrokeStyle
import com.anvret.androidnotes.model.StylusButtonMode
import com.anvret.androidnotes.model.ThemeMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Each test writes the file once: DataStore cannot replace a file on a Windows JVM. */
class DataStoreSettingsRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    @Test
    fun `a new installation has the default settings`() {
        assertEquals(AppSettings(), launchApp { readSettings(it) })
    }

    @Test
    fun `the next launch reads every saved setting`() {
        val changed =
            AppSettings(
                favoriteCount = 6,
                showRulerButton = true,
                stylusButtonMode = StylusButtonMode.PRESS,
                scribbleToErase = false,
                theme = ThemeMode.DARK,
                defaultFormat = PageFormat.LETTER,
                defaultOrientation = PageOrientation.LANDSCAPE,
                defaultBackground = PageBackground.DOTTED,
                pdfStrokeStyle = PdfStrokeStyle.LINE,
            )

        launchApp { store -> DataStoreSettingsRepository(store).update { changed } }

        assertEquals(changed, launchApp { readSettings(it) })
    }

    @Test
    fun `values this version does not know are replaced by valid ones`() {
        val settings = launchApp { store ->
            store.edit {
                it[stringPreferencesKey("theme")] = "SEPIA"
                it[stringPreferencesKey("pdfStrokeStyle")] = "DASHED"
                it[intPreferencesKey("favoriteCount")] = 100
            }
            readSettings(store)
        }

        assertEquals(AppSettings(favoriteCount = AppSettings.FAVORITE_COUNTS.last), settings)
    }

    @Test
    fun `settings that cannot be saved are reported`() {
        // A file where the parent folder should be.
        val blocked = File(folder.newFile("blocked"), "settings.preferences_pb")

        assertThrows(IOException::class.java) {
            launchApp(blocked) { store ->
                DataStoreSettingsRepository(store).update { it.copy(theme = ThemeMode.DARK) }
            }
        }
    }

    private suspend fun readSettings(store: DataStore<Preferences>): AppSettings =
        DataStoreSettingsRepository(store).settings.first()

    /** Runs [block] with a new DataStore on the file, closed at the end. */
    private fun <T> launchApp(
        target: File = file,
        block: suspend (DataStore<Preferences>) -> T,
    ): T = runBlocking {
        val job = Job()
        try {
            block(openPreferences(CoroutineScope(Dispatchers.IO + job)) { target })
        } finally {
            job.cancelAndJoin()
        }
    }
}
