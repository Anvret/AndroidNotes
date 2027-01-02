package com.anvret.androidnotes.data

import android.content.ContentValues
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

private val DEVICE = UUID(1, 1)

/** Opens databases of version 1, built from the schema exported then, with the code of the app. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "${UUID.randomUUID()}.db"

    /** What version 1 drew. Not taken from [PageFormat]: it must not follow a later change. */
    private val sizes =
        mapOf(
            ("A4" to "PORTRAIT") to PageSize(210f, 297f),
            ("A4" to "LANDSCAPE") to PageSize(297f, 210f),
            ("A5" to "PORTRAIT") to PageSize(148f, 210f),
            ("A5" to "LANDSCAPE") to PageSize(210f, 148f),
            ("LETTER" to "PORTRAIT") to PageSize(215.9f, 279.4f),
            ("LETTER" to "LANDSCAPE") to PageSize(279.4f, 215.9f),
        )

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun everyRowOfVersion1IsKeptWithTheSizeItHad() = runBlocking {
        val notebooks =
            // A live notebook, one in the trash, and one whose purge has started.
            listOf(null, 5_000L, 0L).mapIndexed { index, deletedAt ->
                NotebookEntity(
                    id = UUID(2, index.toLong()),
                    title = "L'été n° $index",
                    defaultFormat = PageFormat.LETTER,
                    defaultOrientation = PageOrientation.LANDSCAPE,
                    defaultBackground = PageBackground.DOTTED,
                    createdAt = 1_000,
                    updatedAt = 2_000,
                    deletedAt = deletedAt,
                    deviceId = DEVICE,
                )
            }
        var number = 0
        val pages = notebooks.flatMap { notebook ->
            sizes.flatMap { (paper, size) ->
                listOf(null, 3_000L).map { deletedAt ->
                    PageEntity(
                        id = UUID(3, number.toLong()),
                        notebookId = notebook.id,
                        orderKey = "a${number % 10}V",
                        format = PageFormat.valueOf(paper.first),
                        orientation = PageOrientation.valueOf(paper.second),
                        background = PageBackground.entries[number++ % 4],
                        createdAt = 1_000L + number,
                        updatedAt = 2_000L + number,
                        deletedAt = deletedAt,
                        deviceId = DEVICE,
                        widthMm = size.widthMm,
                        heightMm = size.heightMm,
                        sourceHash = null,
                        sourceKind = null,
                        sourcePageIndex = null,
                    )
                }
            }
        }
        createVersion1 { database ->
            notebooks.forEach { database.insertOrThrow("notebook", null, it.version1Values()) }
            pages.forEach { database.insertOrThrow("page", null, it.version1Values()) }
        }

        // The first query runs the migration, then Room compares every table with its entities.
        val database = NotesDatabase.open(context, name)
        try {
            val dao = database.notebookDao()
            assertEquals(notebooks, notebooks.map { dao.notebook(it.id) })
            assertEquals(pages, pages.map { dao.page(it.id) })
            assertEquals(notebooks.map { it.id }.toSet(), database.assetDao().notebookIds().toSet())
            // The new columns and table work, and so does the cascade.
            val hash = "a".repeat(64)
            val used = pages.last()
            database.assetDao().insert(PageAssetEntity(used.id, hash))
            assertEquals(true, database.assetDao().isUsed(hash))
            // No notebook has a mark, so the one whose purge version 1 started is still there.
            assertEquals(emptyList<UUID>(), dao.purgedNotebooks())
            val purging = notebooks.last().id
            database.trashDao().deleteNotebook(purging)
            assertEquals(notebooks.last(), dao.notebook(purging))
            // The purge of the start gives it its mark, then ends it.
            database.trashDao().startPurge(deletedBefore = 1, now = 9_000)
            assertEquals(listOf(purging), dao.purgedNotebooks())
            database.trashDao().deleteNotebook(purging)
            assertEquals(null, dao.notebook(purging))
            assertEquals(false, database.assetDao().isUsed(hash))
            assertEquals(notebooks.dropLast(1), notebooks.mapNotNull { dao.notebook(it.id) })
        } finally {
            database.close()
        }
    }

    @Test
    fun aMigratedDatabaseHasTheSameTablesAsANewOne() = runBlocking {
        createVersion1 {}
        val migrated = NotesDatabase.open(context, name)
        migrated.notebookDao().allNotebooks()
        migrated.close()
        val migratedTables = openFile().use { it.tables() }
        context.deleteDatabase(name)

        val new = NotesDatabase.open(context, name)
        new.notebookDao().allNotebooks()
        new.close()

        assertEquals(openFile().use { it.tables() }, migratedTables)
        assertEquals(true, "purged_notebook" in migratedTables)
    }

    /** The columns of each table. Their order and the text of the SQL can differ. */
    private fun SQLiteDatabase.tables(): Map<String, Set<List<String?>>> {
        val names =
            rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use {
                generateSequence { if (it.moveToNext()) it.getString(0) else null }.toList()
            }
        return names.associateWith { table ->
            rawQuery("PRAGMA table_info(`$table`)", null).use { info ->
                generateSequence {
                    if (!info.moveToNext()) null
                    // Name, type, not null, default value, place in the primary key.
                    else (1..5).map { info.getString(it) }
                }
                    .toSet()
            }
        }
    }

    @Test
    fun aRefusedMigrationLeavesVersion1AsItWas() {
        createVersion1 { database ->
            val notebook = UUID(2, 0)
            database.execSQL(
                "INSERT INTO notebook VALUES (?, 'T', 'A4', 'PORTRAIT', 'BLANK', 1, 1, NULL, ?)",
                arrayOf("$notebook", "$DEVICE"),
            )
            database.execSQL(
                "INSERT INTO page VALUES (?, ?, 'a0', 'A3', 'PORTRAIT', 'BLANK', 1, 1, NULL, ?)",
                arrayOf("${UUID(3, 0)}", "$notebook", "$DEVICE"),
            )
        }

        val database = NotesDatabase.open(context, name)
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.assetDao().notebookIds() }
        }
        database.close()

        openFile().use { file ->
            assertEquals(1, file.version)
            file.rawQuery("SELECT * FROM page", null).use {
                assertEquals(1, it.count)
                assertEquals(10, it.columnCount)
            }
        }
    }

    private fun openFile(): SQLiteDatabase =
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null)

    private fun createVersion1(fill: (SQLiteDatabase) -> Unit) {
        context.getDatabasePath(name).parentFile?.mkdirs()
        val path = "${NotesDatabase::class.java.name}/1.json"
        val json = instrumentation.context.assets.open(path).bufferedReader().use { it.readText() }
        val schema = JSONObject(json).getJSONObject("database")
        openFile().use { database ->
            for (entity in schema.getJSONArray("entities").objects()) {
                val table = entity.getString("tableName")
                val indices = entity.optJSONArray("indices") ?: JSONArray()
                for (item in listOf(entity) + indices.objects()) {
                    database.execSQL(item.getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) database.execSQL(setup.getString(index))
            fill(database)
            database.version = 1
        }
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private fun NotebookEntity.version1Values() =
        ContentValues().apply {
            put("id", "$id")
            put("title", title)
            put("defaultFormat", defaultFormat.name)
            put("defaultOrientation", defaultOrientation.name)
            put("defaultBackground", defaultBackground.name)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
            put("deletedAt", deletedAt)
            put("deviceId", "$deviceId")
        }

    private fun PageEntity.version1Values() =
        ContentValues().apply {
            put("id", "$id")
            put("notebookId", "$notebookId")
            put("orderKey", orderKey)
            put("format", format.name)
            put("orientation", orientation.name)
            put("background", background.name)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
            put("deletedAt", deletedAt)
            put("deviceId", "$deviceId")
        }
}
