package com.anvret.androidnotes.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import java.util.UUID

/** The metadata of the notes. A new [Database.version] comes with a migration and its test. */
@Database(entities = [NotebookEntity::class, PageEntity::class], version = 1)
@TypeConverters(UuidConverter::class)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun notebookDao(): NotebookDao

    abstract fun trashDao(): TrashDao
}

/** Stores UUIDs as text, as in the file names, rather than as Room's default bytes. */
class UuidConverter {
    @TypeConverter fun toText(id: UUID): String = id.toString()

    @TypeConverter fun toUuid(text: String): UUID = UUID.fromString(text)
}
