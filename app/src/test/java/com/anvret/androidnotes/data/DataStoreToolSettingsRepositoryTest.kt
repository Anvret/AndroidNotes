package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anvret.androidnotes.model.EraserSettings
import com.anvret.androidnotes.model.LassoMode
import com.anvret.androidnotes.model.StrokeTool
import com.anvret.androidnotes.model.ToolSettings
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
class DataStoreToolSettingsRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    @Test
    fun `a new installation has the default tools`() {
        assertEquals(ToolSettings(), launchApp { readTools(it) })
    }

    @Test
    fun `the next launch reads every saved value`() {
        val changed =
            ToolSettings(
                    eraser = EraserSettings(7_000, true),
                    lassoMode = LassoMode.ENCLOSED,
                    lassoScalesWidths = false,
                    lassoSelectsImages = false,
                )
                .withBrush(StrokeTool.PEN) {
                    it.withFavoriteColor(5, 0xFF123456.toInt()).withFavoriteWidth(0, 450)
                }
                .withBrush(StrokeTool.HIGHLIGHTER) {
                    it.withFavoriteWidth(5, 9_990)
                        .copy(color = 0xFF654321.toInt(), width = 4_000, opacity = 77)
                }

        launchApp { store -> DataStoreToolSettingsRepository(store).update { changed } }

        assertEquals(changed, launchApp { readTools(it) })
    }

    @Test
    fun `an installation from before the images of the lasso selects them`() {
        val tools = launchApp { store ->
            store.edit {
                it[stringPreferencesKey("lassoMode")] = "ENCLOSED"
                it[booleanPreferencesKey("lassoScalesWidths")] = false
            }
            readTools(store)
        }

        assertEquals(LassoMode.ENCLOSED, tools.lassoMode)
        assertEquals(false, tools.lassoScalesWidths)
        assertEquals(true, tools.lassoSelectsImages)
    }

    @Test
    fun `only the damaged values are replaced by their defaults`() {
        val tools = launchApp { store ->
            store.edit {
                // Valid.
                it[intPreferencesKey("penFavoriteColor0")] = 0xFF123456.toInt()
                // Transparent, too wide, of another type, unknown.
                it[intPreferencesKey("penFavoriteColor1")] = 0x00123456
                it[intPreferencesKey("penWidth")] = 1_000_000
                it[stringPreferencesKey("highlighterFavoriteWidth3")] = "wide"
                // Invisible.
                it[intPreferencesKey("highlighterOpacity")] = 0
                // The pen is always opaque.
                it[intPreferencesKey("penOpacity")] = 100
                it[stringPreferencesKey("eraserHighlighterOnly")] = "maybe"
                it[intPreferencesKey("eraserSize")] = -1
                it[stringPreferencesKey("lassoMode")] = "MAGIC"
                it[intPreferencesKey("lassoScalesWidths")] = 0
                it[intPreferencesKey("lassoSelectsImages")] = 0
            }
            readTools(store)
        }

        val expected =
            ToolSettings().withBrush(StrokeTool.PEN) { pen ->
                pen.withFavoriteColor(0, 0xFF123456.toInt()).copy(color = pen.color)
            }
        assertEquals(expected, tools)
    }

    @Test
    fun `an opacity of another type is replaced by the default`() {
        val tools = launchApp { store ->
            store.edit { it[stringPreferencesKey("highlighterOpacity")] = "strong" }
            readTools(store)
        }

        assertEquals(ToolSettings(), tools)
    }

    @Test
    fun `an opacity above those of the slider is replaced by the default`() {
        val tools = launchApp { store ->
            store.edit { it[intPreferencesKey("highlighterOpacity")] = 255 }
            readTools(store)
        }

        assertEquals(ToolSettings(), tools)
    }

    @Test
    fun `settings saved before the opacity existed keep their values and get the default one`() {
        val tools = launchApp { store ->
            store.edit {
                it[intPreferencesKey("highlighterColor")] = 0xFF654321.toInt()
                it[intPreferencesKey("highlighterWidth")] = 4_000
            }
            readTools(store)
        }

        val expected =
            ToolSettings().withBrush(StrokeTool.HIGHLIGHTER) {
                it.copy(color = 0xFF654321.toInt(), width = 4_000, opacity = 128)
            }
        assertEquals(expected, tools)
    }

    private suspend fun readTools(store: DataStore<Preferences>): ToolSettings =
        DataStoreToolSettingsRepository(store).toolSettings()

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
