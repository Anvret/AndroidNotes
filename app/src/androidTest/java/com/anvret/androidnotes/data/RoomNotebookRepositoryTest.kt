package com.anvret.androidnotes.data

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.ink.testImage
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the repository and its DAO on the SQLite of the device. */
@RunWith(AndroidJUnit4::class)
class RoomNotebookRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java).build()
    private val dao = database.notebookDao()
    private val trashDao = database.trashDao()

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val preferencesFile = File(context.cacheDir, "${UUID.randomUUID()}.preferences_pb")
    private val deviceIdStore = DeviceIdStore(openPreferences(scope) { preferencesFile })

    private var now = 1_000L
    private val notebooksDirectory = File(context.cacheDir, "${UUID.randomUUID()}")
    private val strokeRepository = JournalStrokeRepository(notebooksDirectory)
    private val repository =
        RoomNotebookRepository(dao, deviceIdStore, strokeRepository, now = { now })

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
        preferencesFile.delete()
        notebooksDirectory.deleteRecursively()
    }

    @Test
    fun aNewNotebookHasOnePageInItsDefaults() = runTest {
        val notebook =
            repository.createNotebook(
                "Maths",
                PageFormat.A5,
                PageOrientation.LANDSCAPE,
                PageBackground.GRID,
            )

        assertEquals(listOf(notebook), notebooks())
        val page = repository.pages(notebook.id).first().single()
        assertEquals(PageFormat.A5, page.format)
        assertEquals(PageOrientation.LANDSCAPE, page.orientation)
        assertEquals(PageBackground.GRID, page.background)
        assertEquals(deviceIdStore.get(), page.deviceId)
    }

    @Test
    fun enumsAndIdsAreStoredAsText() = runTest {
        val notebook = create("Maths")

        database
            .query(
                "SELECT id, defaultFormat, defaultOrientation, defaultBackground FROM notebook",
                null,
            )
            .use {
                it.moveToFirst()
                val row = List(it.columnCount) { column -> it.getString(column) }
                assertEquals(listOf(notebook.id.toString(), "A4", "PORTRAIT", "LINED"), row)
            }
    }

    @Test
    fun aRenamedNotebookComesFirst() = runTest {
        val old = create("Old")
        now = 2_000
        val recent = create("Recent")
        assertEquals(listOf(recent, old), notebooks())

        now = 3_000
        repository.renameNotebook(old.id, "Renamed")

        assertEquals(listOf(old.copy(title = "Renamed", updatedAt = 3_000), recent), notebooks())
    }

    @Test
    fun updatedAtIncreasesWhenTheClockGoesBack() = runTest {
        val notebook = create("Maths")

        now = 500
        repository.renameNotebook(notebook.id, "Physics")

        assertEquals(1_001L, notebooks().single().updatedAt)
    }

    @Test
    fun aDeletedNotebookIsHiddenUntilRestored() = runTest {
        val notebook = create("Maths")
        val pages = repository.pages(notebook.id).first()

        now = 2_000
        repository.deleteNotebook(notebook.id)
        assertTrue(notebooks().isEmpty())
        val trashed = notebook.copy(updatedAt = 2_000, deletedAt = 2_000)
        assertEquals(listOf(trashed), repository.trashedNotebooks.first())

        now = 3_000
        repository.restoreNotebook(notebook.id)
        assertEquals(listOf(notebook.copy(updatedAt = 3_000)), notebooks())
        assertEquals(pages, repository.pages(notebook.id).first())
        assertTrue(repository.trashedNotebooks.first().isEmpty())
    }

    @Test
    fun theLastDeletedNotebookIsFirstInTheTrash() = runTest {
        val first = create("First")
        val second = create("Second")
        now = 2_000
        repository.deleteNotebook(second.id)
        now = 3_000
        repository.deleteNotebook(first.id)

        val ids = repository.trashedNotebooks.first().map { it.id }

        assertEquals(listOf(first.id, second.id), ids)
    }

    @Test
    fun aNotebookWhosePurgeHasStartedCannotBeRestored() = runTest {
        val notebook = create("Maths")
        now = 2_000
        repository.deleteNotebook(notebook.id)

        trashDao.startPurge(deletedBefore = 2_001, now = 3_000)
        repository.restoreNotebook(notebook.id)

        assertTrue(notebooks().isEmpty())
        assertTrue(repository.trashedNotebooks.first().isEmpty())
        assertEquals(listOf(notebook.id), trashDao.notebooksToPurge())
    }

    @Test
    fun thePurgeOnlyStartsForNotebooksDeletedBeforeTheDate() = runTest {
        create("Kept")
        val old = create("Old")
        val recent = create("Recent")
        now = 2_000
        repository.deleteNotebook(old.id)
        now = 3_000
        repository.deleteNotebook(recent.id)

        trashDao.startPurge(deletedBefore = 3_000, now = 4_000)

        assertEquals(listOf(old.id), trashDao.notebooksToPurge())
        assertEquals(listOf(recent.id), repository.trashedNotebooks.first().map { it.id })
    }

    @Test
    fun aPurgedNotebookTakesItsPagesWithItUnlessItIsNotToPurge() = runTest {
        val kept = create("Kept")
        val purged = create("Purged")
        insertPage(purged, "a1", deletedAt = 1_500)
        assertEquals(2, trashDao.pageIds(purged.id).size)
        now = 2_000
        repository.deleteNotebook(purged.id)
        trashDao.startPurge(deletedBefore = 2_001, now = 3_000)

        trashDao.deleteNotebook(purged.id)
        trashDao.deleteNotebook(kept.id)

        assertTrue(trashDao.notebooksToPurge().isEmpty())
        assertTrue(trashDao.pageIds(purged.id).isEmpty())
        assertEquals(listOf(kept), notebooks())
    }

    @Test
    fun deletingTwiceKeepsTheFirstDate() = runTest {
        val notebook = create("Maths")

        now = 2_000
        repository.deleteNotebook(notebook.id)
        now = 3_000
        repository.deleteNotebook(notebook.id)

        database.query("SELECT deletedAt FROM notebook", null).use {
            it.moveToFirst()
            assertEquals(2_000L, it.getLong(0))
        }
    }

    @Test
    fun pagesAreOrderedByTheBytesOfTheirKeyWithoutTheDeletedOnes() = runTest {
        // Upper case sorts before lower case.
        val notebook = create("Maths")
        listOf("aa", "a0V", "Zz", "aA").forEach { insertPage(notebook, it, deletedAt = null) }
        insertPage(notebook, "a1", deletedAt = 2_000)

        val keys = repository.pages(notebook.id).first().map { it.orderKey.value }

        assertEquals(listOf("Zz", "a0", "a0V", "aA", "aa"), keys)
    }

    @Test
    fun pagesOfAnotherNotebookAreNotListed() = runTest {
        val first = create("First")
        val second = create("Second")

        val page = repository.pages(first.id).first().single()

        assertEquals(first.id, page.notebookId)
        assertNull(repository.pages(second.id).first().find { it.id == page.id })
    }

    @Test
    fun aNotebookWithAChangedPageComesFirstAndKeepsItsRow() = runTest {
        val old = create("Old")
        now = 2_000
        val recent = create("Recent")

        now = 3_000
        val edit = repository.appendPage(old.id)
        assertEquals(listOf(old, recent), notebooks())

        now = 4_000
        repository.appendPage(recent.id)
        assertEquals(listOf(recent, old), notebooks())

        now = 5_000
        repository.deletePage(edit.pageId)
        assertEquals(listOf(old, recent), notebooks())
    }

    @Test
    fun aPageRowIsInsertedUpdatedAndFoundOnceDeleted() = runTest {
        val notebook = create("Maths")
        val first = repository.pages(notebook.id).first().single()

        val added = repository.insertPageAfter(first.id).after
        val moved = repository.movePage(added.id, afterPageId = null)!!.after
        assertEquals(listOf(moved, first), repository.pages(notebook.id).first())

        val deletion = repository.deletePage(added.id)
        assertEquals(listOf(first), repository.pages(notebook.id).first())
        assertEquals(
            listOf(added.id, first.id),
            dao.allPages(notebook.id).map { it.id },
        )

        repository.applyPageEdit(deletion.reversed())
        assertEquals(
            listOf(moved.copy(updatedAt = deletion.after.updatedAt + 1), first),
            repository.pages(notebook.id).first(),
        )
    }

    @Test
    fun aCopyHasTheImagesOfThePageAndAnUndoneDeletionGivesThemBack() = runTest {
        val notebook = create("Maths")
        val page = repository.pages(notebook.id).first().single()
        val image = testImage()
        val deleted = testImage().copy(deletedAt = 1)
        database.assetDao().insert(PageAssetEntity(page.id, image.assetHash.value))
        strokeRepository.save(page, StrokeEdit(images = listOf(image, deleted)))

        val copy = repository.duplicatePage(page.id).after
        val copied = strokeRepository.load(copy).images.single()
        assertEquals(image.centerX to image.width, copied.centerX to copied.width)
        assertFalse("another image", copied.id == image.id)
        assertTrue(dao.hasAssets(copy.id))

        val deletion = repository.deletePage(page.id)
        repository.applyPageEdit(deletion.reversed())
        assertEquals(
            listOf(image),
            strokeRepository.load(page).images.filter { it.deletedAt == null },
        )
    }

    @Test
    fun anImportedPageAndItsCopyKeepTheAssetUntilThePurge() = runTest {
        val notebook = create("Maths")
        val source = PageSource(AssetHash("a".repeat(64)), PageSourceKind.PDF, pageIndex = 2)
        val page =
            dao.allPages(notebook.id)
                .single()
                .toModel()
                .copy(
                    id = UUID.randomUUID(),
                    format = PageFormat.CUSTOM,
                    size = PageSize(123.4f, 56.7f),
                    source = source,
                )
        dao.insertPage(page.toEntity(), listOf(PageAssetEntity(page.id, source.hash.value)))
        assertEquals(page, dao.page(page.id)?.toModel())

        val copy = repository.duplicatePage(page.id).after
        assertEquals(page.size to source, copy.size to copy.source)
        repository.deletePage(page.id)
        repository.deletePage(copy.id)
        now = 2_000
        repository.deleteNotebook(notebook.id)
        assertTrue(database.assetDao().isUsed(source.hash.value))

        trashDao.startPurge(deletedBefore = 2_001, now = 3_000)
        trashDao.deleteNotebook(notebook.id)
        assertFalse(database.assetDao().isUsed(source.hash.value))
    }

    @Test
    fun aSourceIsUsedEvenWithoutItsPageAssetRow() = runTest {
        val first = dao.allPages(create("Maths").id).single()
        val hash = "d".repeat(64)
        val page =
            first.copy(
                id = UUID.randomUUID(),
                sourceHash = hash,
                sourceKind = PageSourceKind.IMAGE,
                deletedAt = 2_000,
            )

        dao.insertPage(page, emptyList())

        assertTrue(database.assetDao().isUsed(hash))
    }

    @Test
    fun anAssetIsRegisteredOnceAndOnlyForAPageThatExists() = runTest {
        val page = dao.allPages(create("Maths").id).single()
        val assets = database.assetDao()
        val hash = "b".repeat(64)

        assertFalse(dao.hasAssets(page.id))
        assets.insert(PageAssetEntity(page.id, hash))
        assets.insert(PageAssetEntity(page.id, hash))
        assertTrue(dao.hasAssets(page.id))

        assertTrue(assets.isUsed(hash))
        assertFalse(assets.isUsed("c".repeat(64)))
        val missing = runCatching { assets.insert(PageAssetEntity(UUID.randomUUID(), hash)) }
        assertTrue(missing.exceptionOrNull() is SQLiteConstraintException)
    }

    @Test
    fun updatingAMissingPageChangesNoRow() = runTest {
        val page = dao.allPages(create("Maths").id).single()

        assertEquals(0, dao.updatePage(page.copy(id = UUID.randomUUID())))
        assertNull(dao.page(UUID.randomUUID()))
        assertNull(dao.notebook(UUID.randomUUID()))
    }

    @Test
    fun aNotebookWhosePageCannotBeInsertedIsNotCreated() = runTest {
        val existing = create("Maths")
        val notebook = existing.toEntity().copy(id = UUID.randomUUID())
        val orphan = dao.pages(existing.id).first().single().copy(id = UUID.randomUUID())

        val result = runCatching {
            // The page points to a notebook that does not exist, so its insertion fails.
            dao.insert(notebook, orphan.copy(notebookId = UUID.randomUUID()))
        }

        assertTrue(result.isFailure)
        assertEquals(listOf(existing), notebooks())
    }

    @Test
    fun databaseFailuresAreIOExceptions() = runTest {
        val brokenDao =
            object : NotebookDao by dao {
                override fun notebooks() =
                    flow<List<NotebookEntity>> { throw SQLiteDiskIOException() }

                override suspend fun rename(id: UUID, title: String, now: Long) =
                    throw SQLiteFullException()
            }
        val broken = RoomNotebookRepository(brokenDao, deviceIdStore, strokeRepository)

        val read = runCatching { broken.notebooks.first() }
        val write = runCatching { broken.renameNotebook(UUID.randomUUID(), "Maths") }

        assertTrue(read.exceptionOrNull() is IOException)
        assertTrue(write.exceptionOrNull() is IOException)
    }

    @Test
    fun aMergedRowReplacesOnlyTheOneItWasMadeFrom() = runTest {
        val row = create("Maths").toEntity()
        val merged =
            row.copy(
                title = "Physics",
                defaultFormat = PageFormat.A5,
                defaultOrientation = PageOrientation.LANDSCAPE,
                defaultBackground = PageBackground.DOTTED,
                createdAt = 5,
                updatedAt = 900,
                deletedAt = 800,
                deviceId = UUID.randomUUID(),
            )

        assertEquals(0, replace(merged, seenUpdatedAt = row.updatedAt - 1))
        assertEquals(row, dao.notebook(row.id))
        assertEquals(1, replace(merged, seenUpdatedAt = row.updatedAt))
        assertEquals(merged, dao.notebook(row.id))
        val added = merged.copy(id = UUID.randomUUID(), deletedAt = null)
        dao.insertNotebook(added)
        assertEquals(added, dao.notebook(added.id))
    }

    @Test
    fun aPurgeFromElsewhereStartsWhetherTheNotebookIsInTheTrashOrNot() = runTest {
        val live = create("Maths")
        val trashed = create("Physics")
        val other = create("Other")
        repository.deleteNotebook(trashed.id)

        trashDao.startPurgeOf(live.id, now = 5_000)
        trashDao.startPurgeOf(trashed.id, now = 5_000)
        val started = dao.notebook(live.id)
        trashDao.startPurgeOf(live.id, now = 9_000)

        assertEquals(setOf(live.id, trashed.id), trashDao.notebooksToPurge().toSet())
        assertEquals(started, dao.notebook(live.id))
        assertEquals(listOf(other), notebooks())
    }

    @Test
    fun aStartedPurgeLeavesAMarkThatKeepsItsFirstDate() = runTest {
        val kept = create("Kept")
        val trashed = create("Trashed")
        val neverHere = UUID.randomUUID()
        repository.deleteNotebook(trashed.id)
        assertEquals(emptyList<UUID>(), dao.purgedNotebooks())

        trashDao.startPurge(deletedBefore = Long.MAX_VALUE, now = 5_000)
        trashDao.startPurgeOf(neverHere, now = 6_000)
        trashDao.startPurge(deletedBefore = Long.MAX_VALUE, now = 7_000)
        trashDao.startPurgeOf(neverHere, now = 8_000)
        trashDao.deleteNotebook(trashed.id)

        assertTrue(dao.isPurged(trashed.id))
        assertFalse(dao.isPurged(kept.id))
        val marks =
            database.openHelper.readableDatabase
                .query("SELECT notebookId, purgedAt FROM purged_notebook")
                .use {
                    generateSequence {
                        if (it.moveToNext()) it.getString(0) to it.getLong(1) else null
                    }
                        .toMap()
                }
        assertEquals(mapOf("${trashed.id}" to 5_000L, "$neverHere" to 6_000L), marks)
    }

    @Test
    fun aPurgeThatCannotLeaveItsMarkDoesNotStart() = runTest {
        val notebook = create("Maths")
        repository.deleteNotebook(notebook.id)
        val before = dao.notebook(notebook.id)
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER full_disk BEFORE INSERT ON purged_notebook " +
                "BEGIN SELECT RAISE(ABORT, 'full'); END",
        )

        val all = runCatching { trashDao.startPurge(Long.MAX_VALUE, now = 5_000) }
        val one = runCatching { trashDao.startPurgeOf(notebook.id, now = 5_000) }

        assertTrue(all.isFailure && one.isFailure)
        assertEquals(before, dao.notebook(notebook.id))
    }

    private suspend fun replace(row: NotebookEntity, seenUpdatedAt: Long): Int =
        dao.replaceNotebook(
            row.id,
            seenUpdatedAt,
            row.title,
            row.defaultFormat,
            row.defaultOrientation,
            row.defaultBackground,
            row.createdAt,
            row.updatedAt,
            row.deletedAt,
            row.deviceId,
        )

    private fun runTest(block: suspend () -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    private suspend fun notebooks(): List<Notebook> = repository.notebooks.first()

    private suspend fun create(title: String): Notebook =
        repository.createNotebook(
            title,
            PageFormat.A4,
            PageOrientation.PORTRAIT,
            PageBackground.LINED,
        )

    /** Copies the first page of [notebook]. */
    private suspend fun insertPage(notebook: Notebook, orderKey: String, deletedAt: Long?) {
        val first = dao.allPages(notebook.id).single { it.orderKey == "a0" }
        dao.insertPage(
            first.copy(id = UUID.randomUUID(), orderKey = orderKey, deletedAt = deletedAt),
            emptyList(),
        )
    }
}
