package com.anvret.androidnotes.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import java.util.UUID

/** The metadata of the notes. A new [Database.version] comes with a migration and its test. */
@Database(
    entities =
        [
            NotebookEntity::class,
            PageEntity::class,
            PageAssetEntity::class,
            PurgedNotebookEntity::class,
        ],
    version = 2,
)
@TypeConverters(UuidConverter::class)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun notebookDao(): NotebookDao

    abstract fun trashDao(): TrashDao

    abstract fun assetDao(): AssetDao

    companion object {
        /**
         * Opens the database, once for the whole app. Without a migration from its version, it
         * fails: the notes are never deleted.
         */
        fun open(context: Context, name: String): NotesDatabase =
            Room.databaseBuilder(context, NotesDatabase::class.java, name)
                .addMigrations(Migration1To2)
                .build()
    }
}

/** Stores UUIDs as text, as in the file names, rather than as Room's default bytes. */
class UuidConverter {
    @TypeConverter fun toText(id: UUID): String = id.toString()

    @TypeConverter fun toUuid(text: String): UUID = UUID.fromString(text)
}
