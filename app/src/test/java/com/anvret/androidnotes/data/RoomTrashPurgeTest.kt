package com.anvret.androidnotes.data

import com.anvret.androidnotes.data.assets.FileAssetRepository
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.assetHash
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val DAY = 24 * 60 * 60 * 1000L

class RoomTrashPurgeTest {
    @get:Rule val folder = TemporaryFolder()

    private val now = 100 * DAY
    private val dao = PurgeDao()
    private val files = FailingFileLayer()
    private val notebooks by lazy { File(folder.root, "notebooks") }
    private val thumbnails by lazy { File(folder.root, "thumbnails") }
    private val assets by lazy { File(folder.root, "assets") }

    /** Used by a page of every notebook, except [kept]. */
    private val sharedAsset = assetHash(50).value

    private val kept = UUID(0, 1)
    private val recent = UUID(0, 2)
    private val expired = UUID(0, 3)
    private val otherExpired = UUID(0, 4)

    @Before
    fun createNotebooks() {
        add(kept, deletedAt = null)
        add(recent, deletedAt = now - 30 * DAY)
        add(expired, deletedAt = now - 30 * DAY - 1)
        add(otherExpired, deletedAt = now - 90 * DAY)
    }

    @Test
    fun `only the notebooks deleted for more than 30 days expire`() = runTest {
        purge().purgeExpired()

        assertOnlyLeft(kept, recent)
        assertEquals(mapOf(expired to now, otherExpired to now), dao.marks)
    }

    @Test
    fun `emptying the trash keeps the notebooks that are not in it`() = runTest {
        purge().emptyTrash()

        assertOnlyLeft(kept)
        assertEquals(setOf(recent, expired, otherExpired), dao.marks.keys)
    }

    @Test
    fun `a purge that version 1 left unfinished gets its mark, and keeps the first date`() =
        runTest {
            add(recent, deletedAt = 0)
            dao.marks[expired] = 5

            purge().purgeExpired()

            assertOnlyLeft(kept)
            assertEquals(mapOf(expired to 5L, recent to now, otherExpired to now), dao.marks)
        }

    @Test
    fun `a notebook purged elsewhere goes, in the trash or not, and nothing else`() = runTest {
        purge().purgeNotebook(kept)
        purge().purgeNotebook(recent)
        purge().purgeNotebook(UUID(0, 99))

        assertOnlyLeft(expired, otherExpired)
        // Even the one that this device never had.
        assertEquals(setOf(kept, recent, UUID(0, 99)), dao.marks.keys)
    }

    @Test
    fun `an interrupted emptying is finished at the next start, even for a recent notebook`() =
        runTest {
            // A failure at any step: each file, then the folder, of each notebook.
            for (failAt in 0..8) {
                listOf(recent, expired, otherExpired).forEach { add(it, deletedAt = now - 1) }
                dao.marks.clear()
                val start = files.operations
                files.failure = { if (it - start >= failAt) 0.0 else null }

                val result = runCatching { purge().emptyTrash() }

                assertTrue("failure at $failAt", result.exceptionOrNull() is IOException)
                // Those left are no longer in the trash: they cannot be restored without their ink.
                val left = dao.deletedAt.filterValues { it != null }
                assertTrue(left.isNotEmpty())
                assertTrue(left.values.all { it == 0L })
                assertEquals(setOf(recent, expired, otherExpired), dao.marks.keys)
                files.failure = { null }

                purge().purgeExpired()

                assertOnlyLeft(kept)
            }
        }

    @Test
    fun `a notebook that cannot be purged does not block the others`() = runTest {
        val start = files.operations
        files.failure = { if (it == start) 0.0 else null }

        val result = runCatching { purge().purgeExpired() }

        assertTrue(result.exceptionOrNull() is IOException)
        assertOnlyLeft(kept, recent, expired)
    }

    @Test
    fun `a notebook deleted after the trash was emptied stays in it`() = runTest {
        val purge = purge()
        val slowDisk = CompletableDeferred<Unit>()
        dao.beforePageIds = { slowDisk.await() }
        launch { purge.purgeExpired() }
        runCurrent()

        launch { purge.emptyTrash() }
        runCurrent()
        dao.deletedAt[kept] = now
        slowDisk.complete(Unit)
        advanceUntilIdle()

        assertEquals(now, dao.deletedAt[kept])
        assertOnlyLeft(kept)
    }

    private fun TestScope.purge(): RoomTrashPurge {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val strokes = JournalStrokeRepository(notebooks, dispatcher, files, backgroundScope)
        val assets = FileAssetRepository(assets, notebooks, PurgeAssetDao(), dispatcher, files)
        return RoomTrashPurge(dao, strokes, thumbnails, assets, dispatcher, now = { now })
    }

    @Test
    fun `an asset goes with the last notebook that uses it, even after a failure`() = runTest {
        // Three notebooks of two files and a folder, then their assets.
        files.failure = { if (it >= 9) 0.0 else null }

        val result = runCatching { purge().emptyTrash() }

        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(setOf(kept), dao.deletedAt.keys)
        assertTrue(File(assets, sharedAsset).exists())
        files.failure = { null }

        purge().purgeExpired()

        assertOnlyLeft(kept)
    }

    /**
     * Adds a notebook with one page, its two files, its thumbnail in both themes, its asset and the
     * shared one.
     */
    private fun add(id: UUID, deletedAt: Long?) {
        dao.deletedAt[id] = deletedAt
        val pageId = pageOf(id)
        val directory = File(notebooks, "$id").apply { mkdirs() }
        File(directory, "$pageId.pb").writeBytes(byteArrayOf(1))
        File(directory, "$pageId.journal").writeBytes(byteArrayOf(2))
        thumbnails.mkdirs()
        for (name in thumbnailsOf(id)) File(thumbnails, name).writeBytes(byteArrayOf(3))
        assets.mkdirs()
        for (name in assetsOf(id)) File(assets, name).writeBytes(byteArrayOf(4))
    }

    private fun assertOnlyLeft(vararg ids: UUID) {
        assertEquals(ids.toSet(), dao.deletedAt.keys)
        assertEquals(ids.map { "$it" }.toSet(), notebooks.list()?.toSet())
        assertEquals(ids.flatMap { thumbnailsOf(it) }.toSet(), thumbnails.list()?.toSet())
        for (id in ids) assertEquals(2, File(notebooks, "$id").list()?.size)
        assertEquals(ids.flatMap { assetsOf(it) }.toSet(), assets.list()?.toSet())
    }

    private fun thumbnailsOf(notebookId: UUID) =
        listOf("${pageOf(notebookId)}.webp", "${pageOf(notebookId)}-dark.webp")

    private fun assetsOf(notebookId: UUID) =
        listOfNotNull(
            assetHash(notebookId.leastSignificantBits.toInt()).value,
            sharedAsset.takeIf { notebookId != kept },
        )

    private fun pageOf(notebookId: UUID) = UUID(1, notebookId.leastSignificantBits)

    /** The rows follow those of the notebooks. */
    private inner class PurgeAssetDao : AssetDao {
        override suspend fun insert(pageAsset: PageAssetEntity) = error("Not used by the purge")

        override suspend fun isUsed(hash: String) = dao.deletedAt.keys.any { hash in assetsOf(it) }

        override suspend fun notebookIds() = dao.deletedAt.keys.toList()
    }

    private inner class PurgeDao : TrashDao {
        val deletedAt = LinkedHashMap<UUID, Long?>()
        val marks = LinkedHashMap<UUID, Long>()
        var beforePageIds: suspend () -> Unit = {}

        override suspend fun setPurgeStarted(deletedBefore: Long, now: Long) {
            deletedAt.replaceAll { _, date ->
                if (date != null && date > 0 && date < deletedBefore) 0L else date
            }
        }

        override suspend fun setPurgeStartedOf(id: UUID, now: Long) {
            if (id in deletedAt) deletedAt[id] = 0L
        }

        override suspend fun markStartedPurges(now: Long) {
            for (id in notebooksToPurge()) marks.putIfAbsent(id, now)
        }

        override suspend fun insertMark(mark: PurgedNotebookEntity) {
            marks.putIfAbsent(mark.notebookId, mark.purgedAt)
        }

        override suspend fun notebooksToPurge() = deletedAt.filterValues { it == 0L }.keys.toList()

        override suspend fun pageIds(notebookId: UUID): List<UUID> {
            beforePageIds()
            return listOf(pageOf(notebookId))
        }

        override suspend fun deleteNotebook(id: UUID) {
            if (deletedAt[id] == 0L && id in marks) deletedAt.remove(id)
        }
    }
}
