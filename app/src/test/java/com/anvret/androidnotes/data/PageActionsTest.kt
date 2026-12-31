package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.anvret.androidnotes.data.PageActionException.Reason
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.PageSize
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import com.anvret.androidnotes.model.StrokeTool
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Tests the page actions of [RoomNotebookRepository] with real page files and a fake database. */
@OptIn(ExperimentalCoroutinesApi::class)
class PageActionsTest {
    @get:Rule val folder = TemporaryFolder()

    private val dao = FakeNotebookDao()
    private val files = FailingFileLayer()
    private var now = 1_000L

    @Test
    fun `a page is inserted next to another in the defaults of the notebook`() = runActions {
        val first = pages().single()
        repository.setPageBackground(first.id, PageBackground.BLANK)
        val last = repository.appendPage(notebook.id).after

        val after = repository.insertPageAfter(first.id).after
        val before = repository.insertPageBefore(after.id).after
        val start = repository.insertPageBefore(first.id).after

        assertEquals(listOf(start, before, after, last).map { it.id }, pageIds() - first.id)
        assertEquals(first.id, pageIds()[1])
        for (page in listOf(start, before, after, last)) {
            assertEquals(PageFormat.A5, page.format)
            assertEquals(PageOrientation.LANDSCAPE, page.orientation)
            assertEquals(PageBackground.GRID, page.background)
        }
    }

    @Test
    fun `a page is appended to a notebook without pages`() = runActions {
        repository.deletePage(pages().single().id)

        val page = repository.appendPage(notebook.id).after

        assertEquals(listOf(page), pages())
    }

    @Test
    fun `an inserted page does not take the place of a deleted one`() = runActions {
        val first = pages().single()
        val deleted = repository.appendPage(notebook.id).after
        val last = repository.appendPage(notebook.id).after
        val deletion = repository.deletePage(deleted.id)

        val inserted = repository.insertPageAfter(first.id).after
        repository.applyPageEdit(deletion.reversed())

        assertEquals(listOf(first.id, inserted.id, deleted.id, last.id), pageIds())
        assertEquals(4, pages().map { it.orderKey }.toSet().size)
    }

    @Test
    fun `a duplicate has the settings of the page and copies of its visible strokes`() =
        runActions {
            val page = pages().single()
            repository.setPageBackground(page.id, PageBackground.DOTTED)
            val last = repository.appendPage(notebook.id).after
            val highlighter = stroke(1, StrokeTool.HIGHLIGHTER)
            val erased = stroke(2).withDeletedAt(2_000, now = 2_000)
            // Not on disk yet.
            strokes.save(page, StrokeEdit(listOf(stroke(0), highlighter, erased)))
            now = 5_000

            val copy = repository.duplicatePage(page.id).after

            assertEquals(listOf(page.id, copy.id, last.id), pageIds())
            assertEquals(PageBackground.DOTTED, copy.background)
            assertEquals(page.size, copy.size)
            val copies = restartedStrokes().load(copy).strokes
            assertEquals(
                listOf(highlighter, stroke(0)),
                copies.zip(listOf(highlighter, stroke(0))) { copied, original ->
                    assertEquals(5_000L, copied.createdAt)
                    assertEquals(5_000L, copied.updatedAt)
                    assertEquals(copy.deviceId, copied.deviceId)
                    copied.copy(
                        id = original.id,
                        deviceId = original.deviceId,
                        createdAt = original.createdAt,
                        updatedAt = original.updatedAt,
                    )
                },
            )
            val ids = strokes.load(page).strokes.map { it.id } + copies.map { it.id }
            assertEquals(5, ids.toSet().size)
        }

    @Test
    fun `a duplicate keeps the source and the visible images, and registers their assets`() =
        runActions {
            val page = import(SOURCE)
            val erased = image(2).copy(deletedAt = 2_000)
            strokes.save(page, StrokeEdit(images = listOf(image(0), image(1), erased)))
            now = 5_000

            val duplication = repository.duplicatePage(page.id)

            val copy = duplication.after
            assertEquals(SOURCE, copy.source)
            assertEquals(PageFormat.CUSTOM, copy.format)
            assertEquals(CUSTOM_SIZE, copy.size)
            val images = restartedStrokes().load(copy).images
            assertEquals(
                listOf(image(0), image(1)).map {
                    it.copy(createdAt = 5_000, updatedAt = 5_000, deviceId = copy.deviceId)
                },
                images.mapIndexed { index, copied -> copied.copy(id = image(index).id) },
            )
            assertEquals(
                5,
                (images.map { it.id } + image(0).id + image(1).id + erased.id).toSet().size,
            )
            assertEquals(setOf(SOURCE.hash, assetHash(0), assetHash(1)), assetsOf(copy))

            // Undone then redone, it still has them.
            repository.applyPageEdit(duplication.reversed())
            assertEquals(setOf(SOURCE.hash, assetHash(0), assetHash(1)), assetsOf(copy))
            assertEquals(SOURCE, repository.applyPageEdit(duplication).source)
            assertEquals(images, restartedStrokes().load(copy).images)
        }

    @Test
    fun `undoing the deletion of an imported page gives back its size and its source`() =
        runActions {
            val page = import(SOURCE)

            val deletion = repository.deletePage(page.id)
            assertEquals(setOf(SOURCE.hash), assetsOf(page))
            val restored = repository.applyPageEdit(deletion.reversed())

            assertEquals(page, restored.copy(updatedAt = page.updatedAt))
            assertEquals(setOf(SOURCE.hash), assetsOf(page))
        }

    @Test
    fun `the format and the background of an imported page cannot change`() = runActions {
        val page = import(SOURCE)

        assertRefused(Reason.PAGE_IMPORTED) {
            repository.setPageFormat(page.id, PageFormat.A4, PageOrientation.PORTRAIT)
        }
        assertRefused(Reason.PAGE_IMPORTED) {
            repository.setPageBackground(page.id, PageBackground.DOTTED)
        }
        assertEquals(page, pages().last())
    }

    @Test
    fun `leaving a notebook stops at an imported page without ink`() = runActions {
        val page = import(SOURCE)
        val empty = repository.appendPage(notebook.id).after

        val deleted = repository.deleteEmptyLastPages(notebook.id)

        assertEquals(listOf(empty.id), deleted.map { it.pageId })
        assertEquals(page, pages().last())
    }

    @Test
    fun `leaving a notebook stops at a page whose first image is not saved yet`() = runActions {
        val page = repository.appendPage(notebook.id).after
        val empty = repository.appendPage(notebook.id).after
        dao.assets += PageAssetEntity(page.id, assetHash(0).value)

        val deleted = repository.deleteEmptyLastPages(notebook.id)

        assertEquals(listOf(empty.id), deleted.map { it.pageId })
        assertEquals(page, pages().last())
    }

    @Test
    fun `the size follows the format, and its undo`() = runActions {
        val page = pages().single()

        val change = repository.setPageFormat(page.id, PageFormat.LETTER, PageOrientation.LANDSCAPE)

        assertEquals(PageSize(279.4f, 215.9f), pages().single().size)
        repository.applyPageEdit(change!!.reversed())
        assertEquals(PageSize(210f, 148f), pages().single().size)
    }

    @Test
    fun `the duplicate of an empty page has no ink`() = runActions {
        val copy = repository.duplicatePage(pages().single().id).after

        assertFalse(strokes.hasInk(copy))
    }

    @Test
    fun `a duplicate whose strokes cannot be written does not appear`() = runActions {
        val page = pages().single()
        draw(page)
        // Write the temporary file, then rename it.
        for (failAt in 0..1) {
            val start = files.operations
            files.failure = { if (it - start >= failAt) 0.5 else null }

            val result = runCatching { repository.duplicatePage(page.id) }

            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(listOf(page), pages())
        }

        files.failure = { null }
        val copy = repository.duplicatePage(page.id).after
        assertEquals(1, strokes.load(copy).strokes.size)
    }

    @Test
    fun `a duplicate is visible only once its strokes are on disk`() = runActions {
        val page = pages().single()
        draw(page)
        var strokesOnDisk = 0
        dao.beforeInsertPage = { copy ->
            strokesOnDisk = restartedStrokes().load(copy.toModel()).strokes.size
            // As if the app died here.
            throw IOException("killed")
        }

        val result = runCatching { repository.duplicatePage(page.id) }

        assertTrue(result.isFailure)
        assertEquals(1, strokesOnDisk)
        assertEquals(listOf(page), pages())
    }

    @Test
    fun `a page that cannot be read completely is not duplicated`() = runActions {
        val page = pages().single()
        val directory = File(folder.root, "${notebook.id}").apply { mkdirs() }
        File(directory, "${page.id}.pb").writeBytes(byteArrayOf(1, 2, 3))

        assertRefused(Reason.PAGE_READ_ONLY) { repository.duplicatePage(page.id) }
        assertEquals(listOf(page), pages())
    }

    @Test
    fun `moving a page changes only its key`() = runActions {
        val first = pages().single()
        val second = repository.appendPage(notebook.id).after
        val third = repository.appendPage(notebook.id).after

        val toStart = repository.movePage(third.id, afterPageId = null)!!
        assertEquals(listOf(third.id, first.id, second.id), pageIds())
        assertEquals(
            third.copy(orderKey = toStart.after.orderKey, updatedAt = toStart.after.updatedAt),
            pages().first(),
        )
        assertEquals(listOf(first, second), pages().drop(1))

        repository.movePage(third.id, afterPageId = first.id)
        assertEquals(listOf(first.id, third.id, second.id), pageIds())

        repository.movePage(first.id, afterPageId = second.id)
        assertEquals(listOf(third.id, second.id, first.id), pageIds())
    }

    @Test
    fun `an action that changes nothing writes nothing`() = runActions {
        val first = pages().single()
        val second = repository.appendPage(notebook.id).after
        draw(first)

        assertNull(repository.movePage(first.id, afterPageId = null))
        assertNull(repository.movePage(second.id, afterPageId = first.id))
        assertNull(repository.movePage(second.id, afterPageId = second.id))
        assertNull(repository.setPageBackground(first.id, first.background))
        assertNull(repository.setPageFormat(first.id, first.format, first.orientation))

        assertEquals(listOf(first, second), pages())
    }

    @Test
    fun `the background of a page with ink can change`() = runActions {
        val page = pages().single()
        draw(page)

        repository.setPageBackground(page.id, PageBackground.LINED)

        assertEquals(PageBackground.LINED, pages().single().background)
    }

    @Test
    fun `the format of a page with ink cannot change`() = runActions {
        val page = pages().single()
        // Not on disk yet, in the journal, then in the page file.
        strokes.save(page, StrokeEdit(listOf(stroke(0))))
        assertRefused(Reason.PAGE_HAS_INK) { setA4(page) }
        testScope.runCurrent()
        assertRefused(Reason.PAGE_HAS_INK) { setA4(page) }
        strokes.compact(page)
        testScope.runCurrent()
        assertRefused(Reason.PAGE_HAS_INK) { setA4(page) }

        assertEquals(listOf(page), pages())
    }

    @Test
    fun `ink that arrives during a format change keeps the format`() = runActions {
        val page = pages().single()
        dao.beforeUpdatePage = {
            dao.beforeUpdatePage = {}
            strokes.save(page, StrokeEdit(listOf(stroke(0))))
        }

        assertRefused(Reason.PAGE_HAS_INK) { setA4(page) }

        assertEquals(page, pages().single().copy(updatedAt = page.updatedAt))
        assertEquals(1, strokes.load(page).strokes.size)
    }

    @Test
    fun `every empty page at the end is deleted, but not the first page`() = runActions {
        val first = pages().single()
        val second = repository.appendPage(notebook.id).after
        val last = repository.appendPage(notebook.id).after

        assertEquals(
            listOf(last.id, second.id),
            repository.deleteEmptyLastPages(notebook.id).map { it.pageId },
        )

        assertEquals(listOf(first), pages())
        assertEquals(emptyList<PageEdit>(), repository.deleteEmptyLastPages(notebook.id))
        assertEquals(listOf(first), pages())
    }

    @Test
    fun `the empty pages before a page with ink are kept`() = runActions {
        val empty = repository.appendPage(notebook.id).after
        val inked = repository.appendPage(notebook.id).after
        strokes.save(inked, StrokeEdit(listOf(stroke(0))))
        repository.appendPage(notebook.id)
        repository.appendPage(notebook.id)

        assertEquals(2, repository.deleteEmptyLastPages(notebook.id).size)

        assertEquals(listOf(empty.id, inked.id), pageIds().drop(1))
    }

    @Test
    fun `a last page with ink is kept, even if the ink arrives late`() = runActions {
        val last = repository.appendPage(notebook.id).after
        dao.beforeUpdatePage = {
            dao.beforeUpdatePage = {}
            strokes.save(last, StrokeEdit(listOf(stroke(0))))
        }

        assertEquals(emptyList<PageEdit>(), repository.deleteEmptyLastPages(notebook.id))
        assertEquals(last.id, pageIds().last())
        assertEquals(emptyList<PageEdit>(), repository.deleteEmptyLastPages(notebook.id))
        assertEquals(last.id, pageIds().last())
    }

    @Test
    fun `every action can be undone and redone, with the same IDs`() = runActions {
        val page = pages().single()
        repository.appendPage(notebook.id)
        val actions =
            listOf<suspend () -> PageEdit?>(
                { repository.appendPage(notebook.id) },
                { repository.insertPageBefore(page.id) },
                { repository.insertPageAfter(page.id) },
                { repository.duplicatePage(page.id) },
                { repository.movePage(page.id, pageIds().last()) },
                { repository.setPageBackground(page.id, PageBackground.BLANK) },
                { setA4(page) },
                { repository.deletePage(page.id) },
            )
        // Even with a clock that went back.
        now = 10
        for (action in actions) {
            val before = pages().withoutDates()
            val edit = action()!!
            val after = pages().withoutDates()
            assertTrue(before != after)

            repeat(2) {
                val undone = updatedAt(edit.pageId)
                repository.applyPageEdit(edit.reversed())
                assertEquals(before, pages().withoutDates())
                assertTrue(updatedAt(edit.pageId) > undone)
                repository.applyPageEdit(edit)
                assertEquals(after, pages().withoutDates())
                assertTrue(updatedAt(edit.pageId) > undone + 1)
            }
        }
    }

    @Test
    fun `undo leaves what the action did not change`() = runActions {
        val page = pages().single()
        val edit = repository.setPageBackground(page.id, PageBackground.LINED)!!
        setA4(page)

        repository.applyPageEdit(edit.reversed())

        assertEquals(PageFormat.A4, pages().single().format)
        assertEquals(page.background, pages().single().background)
    }

    @Test
    fun `undoing a move does not take the key that another page got since`() = runActions {
        val first = pages().single()
        val moved = repository.appendPage(notebook.id).after
        val edit = repository.movePage(moved.id, afterPageId = null)!!
        // Gets the key that the moved page had.
        val added = repository.appendPage(notebook.id).after
        assertEquals(moved.orderKey, added.orderKey)

        repeat(2) {
            repository.applyPageEdit(edit.reversed())
            assertEquals(listOf(first.id, added.id, moved.id), pageIds())
            assertEquals(3, pages().map { it.orderKey }.toSet().size)
            repository.applyPageEdit(edit)
            assertEquals(listOf(moved.id, first.id, added.id), pageIds())
        }
    }

    @Test
    fun `actions on a missing or deleted page are refused`() = runActions {
        val deletion = repository.deletePage(repository.appendPage(notebook.id).pageId)
        val before = pages()

        for (id in listOf(UUID.randomUUID(), deletion.pageId)) {
            for (action in actionsOn(id)) assertRefused(Reason.PAGE_MISSING, action)
            assertRefused(Reason.PAGE_MISSING) { repository.movePage(before.single().id, id) }
        }
        val unknown = deletion.after.copy(id = UUID.randomUUID())
        assertRefused(Reason.PAGE_MISSING) {
            repository.applyPageEdit(PageEdit(before = unknown, after = unknown))
        }

        assertEquals(before, pages())
    }

    @Test
    fun `actions in a deleted notebook are refused`() = runActions {
        val page = pages().single()
        val edit = repository.setPageBackground(page.id, PageBackground.LINED)!!
        val before = pages()
        repository.deleteNotebook(notebook.id)

        for (action in actionsOn(page.id)) assertRefused(Reason.NOTEBOOK_MISSING, action)
        assertRefused(Reason.NOTEBOOK_MISSING) { repository.appendPage(notebook.id) }
        assertRefused(Reason.NOTEBOOK_MISSING) { repository.deleteEmptyLastPages(notebook.id) }
        assertRefused(Reason.NOTEBOOK_MISSING) { repository.applyPageEdit(edit.reversed()) }
        assertRefused(Reason.NOTEBOOK_MISSING) { repository.appendPage(UUID.randomUUID()) }

        assertEquals(before, pages())
    }

    @Test
    fun `simultaneous insertions get different keys, even if a caller is cancelled`() = runActions {
        val first = pages().single()
        val gate = CompletableDeferred<Unit>()
        dao.beforeInsertPage = { gate.await() }

        val jobs = List(2) { testScope.launch { repository.insertPageAfter(first.id) } }
        testScope.runCurrent()
        jobs[0].cancel()
        gate.complete(Unit)
        jobs.forEach { it.join() }

        assertEquals(3, pages().map { it.orderKey }.toSet().size)
    }

    private inner class Actions(val testScope: TestScope) {
        val strokes = restartedStrokes(files)
        val repository =
            RoomNotebookRepository(dao, DeviceIdStore(MemoryPreferences()), strokes, now = { now })
        lateinit var notebook: Notebook

        fun restartedStrokes(files: FailingFileLayer = FailingFileLayer()) =
            JournalStrokeRepository(
                folder.root,
                StandardTestDispatcher(testScope.testScheduler),
                files,
                testScope.backgroundScope,
            )

        suspend fun pages(): List<Page> = repository.pages(notebook.id).first()

        suspend fun pageIds(): List<UUID> = pages().map { it.id }

        fun draw(page: Page) {
            strokes.save(page, StrokeEdit(listOf(stroke(0))))
            testScope.runCurrent()
        }

        suspend fun setA4(page: Page): PageEdit? =
            repository.setPageFormat(page.id, PageFormat.A4, PageOrientation.PORTRAIT)

        fun actionsOn(id: UUID) =
            listOf<suspend () -> PageEdit?>(
                { repository.insertPageBefore(id) },
                { repository.insertPageAfter(id) },
                { repository.duplicatePage(id) },
                { repository.deletePage(id) },
                { repository.movePage(id, afterPageId = null) },
                { repository.setPageBackground(id, PageBackground.DOTTED) },
                { repository.setPageFormat(id, PageFormat.LETTER, PageOrientation.PORTRAIT) },
            )
    }

    /** Adds an imported page at the end, as an import will. */
    private suspend fun Actions.import(source: PageSource): Page {
        val page =
            repository
                .appendPage(notebook.id)
                .after
                .copy(format = PageFormat.CUSTOM, size = CUSTOM_SIZE, source = source)
        dao.insertPage(page.toEntity(), listOf(PageAssetEntity(page.id, source.hash.value)))
        return page
    }

    private fun assetsOf(page: Page): Set<AssetHash> =
        dao.assets.filter { it.pageId == page.id }.map { AssetHash(it.hash) }.toSet()

    /** Runs [block] on a notebook with one page, whose defaults are A5, landscape and grid. */
    private fun runActions(block: suspend Actions.() -> Unit) = runTest {
        val actions = Actions(this)
        actions.notebook =
            actions.repository.createNotebook(
                "Maths",
                PageFormat.A5,
                PageOrientation.LANDSCAPE,
                PageBackground.GRID,
            )
        actions.block()
    }

    private suspend fun assertRefused(reason: Reason, action: suspend () -> Any?) {
        val error = runCatching { action() }.exceptionOrNull()
        assertEquals(reason, (error as? PageActionException)?.reason)
    }

    private suspend fun updatedAt(pageId: UUID): Long = dao.page(pageId)!!.updatedAt

    private fun List<Page>.withoutDates() = map { it.copy(updatedAt = 0) }
}

private val SOURCE = PageSource(assetHash(9), PageSourceKind.PDF, pageIndex = 3)
private val CUSTOM_SIZE = PageSize(123.4f, 56.7f)

private val PAGE_ORDER = compareBy<PageEntity>({ it.orderKey }, { it.id.toString() })

/** Only what the page actions need: the other flows are empty and the other functions fail. */
private class FakeNotebookDao : NotebookDao by emptyDao() {
    private val notebooks = mutableMapOf<UUID, NotebookEntity>()
    private val pages = MutableStateFlow(emptyMap<UUID, PageEntity>())

    var beforeInsertPage: suspend (PageEntity) -> Unit = {}
    var beforeUpdatePage: () -> Unit = {}

    override fun pages(notebookId: UUID): Flow<List<PageEntity>> = pages.map { all ->
        all.values.inOrder(notebookId).filter { it.deletedAt == null }
    }

    override suspend fun insert(notebook: NotebookEntity, firstPage: PageEntity) {
        notebooks[notebook.id] = notebook
        pages.value += firstPage.id to firstPage
    }

    override suspend fun delete(id: UUID, now: Long) {
        notebooks[id] = notebooks.getValue(id).copy(deletedAt = now)
    }

    override suspend fun notebook(id: UUID): NotebookEntity? = notebooks[id]

    override suspend fun page(id: UUID): PageEntity? = pages.value[id]

    override suspend fun allPages(notebookId: UUID): List<PageEntity> =
        pages.value.values.inOrder(notebookId)

    /** The rows of `page_asset`. */
    val assets = mutableSetOf<PageAssetEntity>()

    override suspend fun hasAssets(pageId: UUID) = assets.any { it.pageId == pageId }

    override suspend fun insertPage(page: PageEntity, assets: List<PageAssetEntity>) {
        beforeInsertPage(page)
        this.assets += assets
        pages.value += page.id to page
    }

    override suspend fun updatePage(page: PageEntity): Int {
        beforeUpdatePage()
        if (page.id !in pages.value) return 0
        pages.value += page.id to page
        return 1
    }

    private fun Collection<PageEntity>.inOrder(notebookId: UUID): List<PageEntity> = filter {
        it.notebookId == notebookId
    }
        .sortedWith(PAGE_ORDER)
}

private fun emptyDao(): NotebookDao =
    Proxy.newProxyInstance(
        NotebookDao::class.java.classLoader,
        arrayOf(NotebookDao::class.java),
    ) { _, method, _ ->
        if (method.returnType != Flow::class.java) throw UnsupportedOperationException(method.name)
        emptyFlow<Any>()
    } as NotebookDao

private class MemoryPreferences : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())

    override suspend fun updateData(
        transform: suspend (t: Preferences) -> Preferences,
    ): Preferences = transform(data.value).also { data.value = it }
}
