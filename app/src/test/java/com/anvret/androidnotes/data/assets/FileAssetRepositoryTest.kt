package com.anvret.androidnotes.data.assets

import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.strokes.DiskFileLayer
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.model.AssetHash
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** SHA-256 of "abc", from the specification. */
private val ABC = AssetHash("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

class FileAssetRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    /** Without a notebook, no asset is ever deleted. */
    private val dao = FakeAssetDao().apply { notebooks += UUID(7, 7) }
    private val files = FailingFileLayer()
    private val directory by lazy { File(folder.root, "assets") }
    private val notebooks by lazy { File(folder.root, "notebooks") }

    @Test
    fun `an imported file is complete under its hash before it is used`() = runTest {
        val repository = repository()

        val hash =
            repository.import(open("abc")) {
                assertEquals("abc", File(directory, ABC.value).readText())
                repository.addToPage(PAGE.id, it)
                it
            }

        assertEquals(ABC, hash)
        assertEquals("abc", repository.find(hash)?.readText())
        assertEquals(setOf(PageAssetEntity(PAGE.id, hash.value)), dao.rows)
        assertStored(ABC)
        assertNull(repository.find(assetHash(0)))
    }

    @Test
    fun `the same file imported many times at once is stored once`() = runBlocking {
        val repository = FileAssetRepository(directory, notebooks, dao, Dispatchers.IO)
        val content = ByteArray(300_000) { (it * 31).toByte() }

        val hashes =
            List(20) { number ->
                    async(Dispatchers.IO) {
                        repository.import({ ByteArrayInputStream(content) }) {
                            repository.addToPage(UUID(1, number.toLong()), it)
                            it
                        }
                    }
                }
                .awaitAll()
        repository.deleteUnused()

        assertStored(hashes.distinct().single())
        assertArrayEquals(content, repository.find(hashes[0])?.readBytes())
        assertEquals(20, dao.rows.size)
    }

    @Test
    fun `importing a file again repairs a damaged asset`() = runTest {
        directory.mkdirs()
        File(directory, ABC.value).writeText("abd")

        repository().import(open("abc")) {}

        assertEquals("abc", File(directory, ABC.value).readText())
    }

    @Test
    fun `a good asset already here is not written again, and is kept until its row`() = runTest {
        val repository = repository()
        repository.import(open("abc")) {}
        val writes = files.operations

        repository.importAll {
            val hash = import({ error("Read again") }, ABC)
            assertEquals(ABC, hash)
            assertEquals(writes, files.operations)
            repository.deleteUnused()
            assertStored(ABC)
            repository.addToPage(PAGE.id, hash)
        }
        repository.deleteUnused()

        assertStored(ABC)
    }

    @Test
    fun `a damaged asset already here is written again when its hash is expected`() = runTest {
        directory.mkdirs()
        File(directory, ABC.value).writeText("abd")

        repository().importAll { import(open("abc"), ABC) }

        assertEquals("abc", File(directory, ABC.value).readText())
    }

    @Test
    fun `a damaged asset that cannot be written again is not held`() = runTest {
        val repository = repository()
        directory.mkdirs()
        File(directory, ABC.value).writeText("abd")
        val start = files.operations
        files.failure = { if (it >= start) 0.5 else null }

        val result = runCatching {
            repository.importAll {
                import(open("abc"), ABC)
                error("Not stored")
            }
        }

        assertTrue(result.exceptionOrNull() is IOException)
        files.failure = { null }
        repository.deleteUnused()
        assertStored()
    }

    @Test
    fun `a file with another hash than expected is refused and leaves nothing`() = runTest {
        var isUsed = false

        val result = runCatching {
            repository().import(open("abd"), expected = ABC) { isUsed = true }
        }

        assertTrue(result.exceptionOrNull() is IOException)
        assertFalse(isUsed)
        assertStored()
        repository().import(open("abc"), expected = ABC) {}
        assertStored(ABC)
    }

    @Test
    fun `a full disk stores nothing, and the next import works`() = runTest {
        // Write the temporary file, then rename it.
        for (failAt in 0..1) {
            val start = files.operations
            files.failure = { if (it - start == failAt) 0.5 else null }

            val result = runCatching { repository().import(open("abc")) { error("Not stored") } }

            assertTrue("failure at $failAt", result.exceptionOrNull() is IOException)
            assertStored()
        }
        repository().import(open("abc")) {}
        assertStored(ABC)
    }

    @Test
    fun `a source that cannot be read to its end stores nothing`() = runTest {
        val broken =
            object : InputStream() {
                private var left = 100_000

                override fun read(): Int = if (left-- > 0) 1 else throw IOException("Gone")
            }
        val repository = FileAssetRepository(directory, notebooks, dao, files = DiskFileLayer)

        val result = runCatching { repository.import({ broken }) { error("Not stored") } }

        assertTrue(result.exceptionOrNull() is IOException)
        assertStored()
    }

    @Test
    fun `what a crash leaves at any step is deleted by the next purge`() = runTest {
        // Nothing works any more after the crash, not even the deletion of the temporary file.
        for (crashAt in 0..2) {
            val start = files.operations
            files.failure = { if (it - start >= crashAt) 0.5 else null }
            // At 2, the file has its name but the app dies before the row is saved.
            runCatching { repository().import(open("abc")) { throw IOException("Killed") } }
            files.failure = { null }
            assertEquals("crash at $crashAt", 1, directory.list()?.size)

            // Another instance: the app was restarted.
            repository().deleteUnused()

            assertStored()
        }
    }

    @Test
    fun `an asset is deleted only when no page uses it, and other files are left alone`() =
        runTest {
            val repository = repository()
            repository.import(open("abc")) { repository.addToPage(PAGE.id, it) }
            val other = repository.import(open("other")) { it }
            File(directory, "readme").writeText("Not ours")

            repository.deleteUnused()
            assertNull(repository.find(other))
            assertEquals("abc", repository.find(ABC)?.readText())

            dao.rows.clear()
            repository.deleteUnused()
            assertNull(repository.find(ABC))
            assertEquals(listOf("readme"), directory.list()?.toList())
        }

    @Test
    fun `the source of a page is kept even without its row`() = runTest {
        val repository = repository()
        repository.import(open("abc")) { dao.sourceHashes += it.value }

        repository.deleteUnused()
        assertStored(ABC)

        dao.sourceHashes.clear()
        repository.deleteUnused()
        assertStored()
    }

    @Test
    fun `a purge during an import of several files keeps them all until their rows are saved`() =
        runTest {
            val repository = repository()
            val texts = listOf("a", "b", "c", "a")

            repository.importAll {
                val hashes = texts.map { text ->
                    import(open(text), null).also { repository.deleteUnused() }
                }
                // As a new page with its assets, inserted in one transaction.
                assertEquals(3, directory.list()?.size)
                hashes.drop(1).forEach { dao.rows += PageAssetEntity(PAGE.id, it.value) }
            }
            repository.deleteUnused()
            assertEquals(dao.rows.map { it.hash }.toSet(), directory.list()?.toSet())

            dao.rows.clear()
            repository.deleteUnused()
            assertStored()
        }

    @Test
    fun `one file of several that fails releases the others`() = runTest {
        val repository = repository()

        val result = runCatching {
            repository.importAll {
                import(open("a"), null)
                import(open("b"), ABC)
            }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(1, directory.list()?.size)

        repository.deleteUnused()
        assertStored()
    }

    @Test
    fun `an importer kept after its import stores nothing`() = runTest {
        val repository = repository()
        val importer = repository.importAll { this }

        val result = runCatching { importer.import(open("abc"), null) }

        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertStored()
    }

    @Test
    fun `a page cannot use an asset that was purged`() = runTest {
        val repository = repository()
        repository.import(open("abc")) { repository.addToPage(PAGE.id, it) }
        dao.rows.clear()
        repository.deleteUnused()

        val result = runCatching { repository.addToPage(PAGE.id, ABC) }

        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `a page from elsewhere is registered even without its files, which are then kept`() =
        runTest {
            val repository = repository()
            val missing = assetHash(0)
            repository.import(open("abc")) { repository.addToPage(UUID(1, 1), it) }

            assertEquals(
                setOf(missing),
                repository.addAllToPage(PAGE.id, setOf(ABC, missing)),
            )
            assertEquals(emptySet<AssetHash>(), repository.addAllToPage(PAGE.id, emptySet()))

            assertTrue(PageAssetEntity(PAGE.id, missing.value) in dao.rows)
            dao.rows -= PageAssetEntity(UUID(1, 1), ABC.value)
            repository.deleteUnused()
            assertStored(ABC)
        }

    @Test
    fun `a purge during an import keeps its files, whatever the step`() = runTest {
        val repository = repository()
        val beforeRow = CompletableDeferred<Unit>()
        launch {
            repository.import(open("abc")) {
                beforeRow.await()
                repository.addToPage(PAGE.id, it)
            }
        }
        runCurrent()
        assertStored(ABC)

        repository.deleteUnused()
        assertStored(ABC)

        beforeRow.complete(Unit)
        advanceUntilIdle()
        repository.deleteUnused()
        assertStored(ABC)
    }

    @Test
    fun `a purge keeps the temporary file of a running import`() = runTest {
        lateinit var repository: FileAssetRepository
        val content =
            object : ByteArrayInputStream("abc".toByteArray()) {
                override fun close() {
                    // While the file is still open for the import.
                    File(directory, "${UUID(1, 1)}.tmp").writeText("From a crash")
                    runBlocking { repository.deleteUnused() }
                    assertTrue(directory.list()!!.single().endsWith(".tmp"))
                    super.close()
                }
            }
        repository = FileAssetRepository(directory, notebooks, dao, Dispatchers.Unconfined)

        repository.import({ content }) { repository.addToPage(PAGE.id, it) }

        assertStored(ABC)
    }

    @Test
    fun `an import of an asset being deleted waits, then stores it again`() = runTest {
        val repository = repository()
        repository.import(open("abc")) {}
        val slowCheck = CompletableDeferred<Unit>()
        dao.beforeIsUsed = { slowCheck.await() }
        launch { repository.deleteUnused() }
        runCurrent()

        launch { repository.import(open("abc")) { repository.addToPage(PAGE.id, it) } }
        runCurrent()
        assertTrue(dao.rows.isEmpty())
        slowCheck.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, dao.rows.size)
        assertStored(ABC)
    }

    @Test
    fun `a cancelled import holds nothing any more`() = runTest {
        val repository = repository()
        val import = launch {
            repository.import(open("abc")) { CompletableDeferred<Unit>().await() }
        }
        runCurrent()

        import.cancelAndJoin()
        repository.deleteUnused()

        assertStored()
    }

    @Test
    fun `nothing is deleted when the database lost its notebooks`() = runTest {
        val repository = repository()
        repository.import(open("abc")) {}

        // Only imported pages without ink: no notebook has a folder.
        dao.notebooks.clear()
        repository.deleteUnused()
        assertStored(ABC)

        // A new notebook was created since, and an old one had ink.
        dao.notebooks += UUID(7, 7)
        File(notebooks, "${PAGE.notebookId}").mkdirs()
        repository.deleteUnused()
        assertStored(ABC)

        dao.notebooks += PAGE.notebookId
        repository.deleteUnused()
        assertStored()
    }

    @Test
    fun `an asset that cannot be deleted does not block the others`() = runTest {
        val repository = repository()
        for (text in listOf("a", "b", "c")) repository.import(open(text)) {}
        val start = files.operations
        files.failure = { if (it == start) 0.0 else null }

        val result = runCatching { repository.deleteUnused() }

        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(1, directory.list()?.size)
        files.failure = { null }
        repository.deleteUnused()
        assertStored()
    }

    private fun open(text: String) = { ByteArrayInputStream(text.toByteArray()) }

    /** The only file is this asset, or there is none. */
    private fun assertStored(hash: AssetHash? = null) =
        assertEquals(listOfNotNull(hash?.value), directory.list().orEmpty().toList())

    private fun TestScope.repository() =
        FileAssetRepository(directory, notebooks, dao, StandardTestDispatcher(testScheduler), files)
}
