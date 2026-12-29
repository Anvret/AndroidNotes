package com.anvret.androidnotes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.anvret.androidnotes.data.DataStoreSettingsRepository
import com.anvret.androidnotes.data.DataStoreToolbarRepository
import com.anvret.androidnotes.data.DeviceIdStore
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.NotesDatabase
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.ToolbarRepository
import com.anvret.androidnotes.data.openPreferences
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * Builds the objects shared by the whole app. The [AndroidNotesApp] owns the only instance, and the
 * [scope] of the work that goes on after a screen is closed.
 */
class AppContainer(context: Context, scope: CoroutineScope) {
    private val database =
        Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db").build()

    /** Everything kept in DataStore. Two instances on the same file would fail: share this one. */
    val preferences: DataStore<Preferences> = openPreferences {
        context.preferencesDataStoreFile("settings")
    }

    val deviceIdStore = DeviceIdStore(preferences)

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(preferences)

    val toolbarRepository: ToolbarRepository = DataStoreToolbarRepository(preferences)

    /** One instance for the whole app: it holds the single writer of each page (ADR 0002). */
    val strokeRepository: StrokeRepository =
        JournalStrokeRepository(File(context.filesDir, "notebooks"))

    /** One instance for the whole app: it runs the page actions one at a time. */
    val notebookRepository: NotebookRepository =
        RoomNotebookRepository(database.notebookDao(), deviceIdStore, strokeRepository)

    val openNotebooks = OpenNotebooks(notebookRepository, scope)
}
