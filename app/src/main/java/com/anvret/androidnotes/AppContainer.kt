package com.anvret.androidnotes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.anvret.androidnotes.data.DeviceIdStore
import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.NotesDatabase
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.RoomTrashPurge
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.TrashPurge
import com.anvret.androidnotes.data.openPreferences
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import java.io.File

/** Builds the objects shared by the whole app. The [AndroidNotesApp] owns the only instance. */
class AppContainer(context: Context) {
    private val database =
        Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db").build()

    /** Everything kept in DataStore. Two instances on the same file would fail: share this one. */
    val preferences: DataStore<Preferences> = openPreferences {
        context.preferencesDataStoreFile("settings")
    }

    val deviceIdStore = DeviceIdStore(preferences)

    val notebookRepository: NotebookRepository =
        RoomNotebookRepository(database.notebookDao(), deviceIdStore)

    /** One instance for the whole app: it holds the single writer of each page (ADR 0002). */
    val strokeRepository: StrokeRepository =
        JournalStrokeRepository(File(context.filesDir, "notebooks"))

    val trashPurge: TrashPurge =
        RoomTrashPurge(
            database.trashDao(),
            strokeRepository,
            thumbnailsDirectory = File(context.cacheDir, "thumbnails"),
        )
}
