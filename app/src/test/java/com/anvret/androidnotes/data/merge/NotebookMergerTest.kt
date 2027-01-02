package com.anvret.androidnotes.data.merge

import com.anvret.androidnotes.data.AssetDao
import com.anvret.androidnotes.data.DamagedFile
import com.anvret.androidnotes.data.DeviceIdStore
import com.anvret.androidnotes.data.FakeNotebookDao
import com.anvret.androidnotes.data.FakeTrashDao
import com.anvret.androidnotes.data.HiddenInk
import com.anvret.androidnotes.data.InkEdit
import com.anvret.androidnotes.data.MemoryPreferences
import com.anvret.androidnotes.data.NotebookCopy
import com.anvret.androidnotes.data.NotebookMergeResult
import com.anvret.androidnotes.data.NotebookOutcome
import com.anvret.androidnotes.data.OpenInk
import com.anvret.androidnotes.data.OpenNotebooks
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.PageCopy
import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.data.PageOutcome
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.RoomNotebookRepository
import com.anvret.androidnotes.data.RoomTrashPurge
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.data.TRASH_RETENTION
import com.anvret.androidnotes.data.TrashDao
import com.anvret.androidnotes.data.assets.FileAssetRepository
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.data.strokes.FailingFileLayer
import com.anvret.androidnotes.data.strokes.JournalStrokeRepository
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.PageContent
import com.anvret.androidnotes.data.strokes.encodePageFile
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.readPageFile
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.data.strokes.withFooter
import com.anvret.androidnotes.data.toEntity
import com.anvret.androidnotes.data.toModel
import com.anvret.androidnotes.ink.EditorSession
import com.anvret.androidnotes.ink.testSession
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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

/** Merges with real page files and a fake database. */
class NotebookMergerTest {
    @get:Rule val folder = TemporaryFolder()

    private val otherPage = OTHER_PAGE

    // Properties, on generated notebooks.

    @Test
    fun `copies give the same notebook in any order, and writing them again changes no file`() =
        runTest {
            val random = Random(870)
            repeat(40) { case ->
                val copies = List(3) { randomNotebook(random) }
                val results =
                    listOf(listOf(0, 1, 2), listOf(2, 0, 1), listOf(1, 2, 0, 1)).mapIndexed {
                        index,
                        order ->
                        val device = Device("$case-$index")
                        for (copy in order) assertTrue(device.merge(copies[copy]).isComplete)
                        val files = device.fileBytes()
                        for (copy in order) assertTrue(device.merge(copies[copy]).isComplete)
                        assertEquals(files, device.fileBytes())
                        device.notebook()
                    }
                assertEquals("case $case", 1, results.toSet().size)

                val merged = results.first()
                val pages = copies.flatMap { it.pages.values }
                assertEquals(
                    expectedDeletedAt(
                        copies.map { it.row.updatedAt to it.row.deletedAt },
                        pages.flatMap { it.content.dates },
                    ),
                    merged.row.deletedAt,
                )
                for ((id, states) in pages.groupBy { it.page.id }) {
                    assertEquals(
                        expectedDeletedAt(
                            states.map { it.page.updatedAt to it.page.deletedAt },
                            states.flatMap { it.content.dates },
                        ),
                        merged.pages.getValue(id).page.deletedAt,
                    )
                }
            }
        }

    @Test
    fun `two devices that merge each other end up with the same notebook`() = runTest {
        val random = Random(871)
        repeat(60) { case ->
            val a = Device("a$case").apply { put(randomNotebook(random)) }
            val b = Device("b$case").apply { put(randomNotebook(random)) }

            a.merge(b.notebook())
            b.merge(a.notebook())
            a.merge(b.notebook())

            assertEquals("case $case", a.notebook(), b.notebook())
        }
    }

    @Test
    fun `a merge killed at any step loses nothing, and the next one finishes it`() = runTest {
        val random = Random(872)
        repeat(25) { case ->
            val local = randomNotebook(random).takeIf { case % 5 != 0 }
            val copy = randomNotebook(random)
            val whole = Device("whole$case").apply { local?.let { put(it) } }
            val stepsBefore = whole.steps
            whole.merge(copy)
            val expected = whole.notebook()

            for (killedAt in 0 until whole.steps - stepsBefore) {
                val device = Device("$case-$killedAt").apply { local?.let { put(it) } }
                device.failFrom = device.steps + killedAt
                runCatching { device.merge(copy) }
                device.failFrom = Int.MAX_VALUE
                device.restart()

                val left = device.notebookOrNull()
                for ((id, page) in local?.pages.orEmpty()) {
                    val strokes = left?.pages?.get(id)?.content?.strokes.orEmpty()
                    val ids = strokes.map { it.id }
                    assertTrue(ids.containsAll(page.content.strokes.map { it.id }))
                }
                assertTrue(device.merge(copy).isComplete)
                assertEquals("case $case killed at $killedAt", expected, device.notebook())
            }
        }
    }

    @Test
    fun `a merge killed at any step does not change what the next copies give`() = runTest {
        val random = Random(873)
        repeat(25) { case ->
            val local = randomNotebook(random).takeIf { case % 5 != 0 }
            val killed = randomNotebook(random)
            val other = randomNotebook(random)
            val whole = Device("whole$case").apply { local?.let { put(it) } }
            val stepsBefore = whole.steps
            whole.merge(killed)
            val steps = whole.steps - stepsBefore
            whole.merge(other)
            val expected = whole.notebook()

            for (killedAt in 0 until steps) {
                val device = Device("$case-$killedAt").apply { local?.let { put(it) } }
                device.failFrom = device.steps + killedAt
                runCatching { device.merge(killed) }
                device.failFrom = Int.MAX_VALUE
                device.restart()

                assertTrue(device.merge(other).isComplete)
                val pages = device.notebook().pages
                for ((id, page) in local?.pages.orEmpty() + other.pages) {
                    val ids = pages.getValue(id).content.strokes.map { it.id }
                    assertTrue(ids.containsAll(page.content.strokes.map { it.id }))
                }
                device.merge(killed)
                assertEquals("case $case killed at $killedAt", expected, device.notebook())
            }
        }
    }

    // A notebook that is new on this device.

    @Test
    fun `a new notebook arrives with its ink, even if its assets are missing`() = runTest {
        val device = Device()
        val here = device.addAsset("here")
        val image = image(0)
        val known = image(1).copy(assetHash = here)
        val copy = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(image, known)))

        val result = device.merge(copy)

        assertEquals(setOf(image.assetHash), result.missingAssets)
        assertEquals(PageOutcome.Merged, result.pages[PAGE.id])
        assertEquals(copy, device.notebook())
        assertEquals(
            setOf(image, known).map { PageAssetEntity(PAGE.id, it.assetHash.value) }.toSet(),
            device.dao.assets,
        )
    }

    @Test
    fun `a notebook purged here, or elsewhere before it came, never comes back with its ID`() =
        runTest {
            val copy = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0))))
            for (isHere in listOf(true, false)) {
                val device = Device("$isHere")
                if (isHere) device.put(copy)
                val mark = device.app.merger.applyPurgeMark(NOTEBOOK.id)
                assertEquals(NotebookOutcome.PURGED, mark)
                assertEquals(setOf(NOTEBOOK.id), device.dao.purged.keys)
                val date = device.dao.purged.getValue(NOTEBOOK.id)

                repeat(2) {
                    assertEquals(NotebookOutcome.PURGED, device.merge(copy).notebook)
                    device.app.merger.applyPurgeMark(NOTEBOOK.id)
                    device.restart()
                }

                assertNull(device.notebookOrNull())
                assertEquals(emptyMap<String, List<Byte>>(), device.fileBytes())
                assertEquals(date, device.dao.purged[NOTEBOOK.id])
            }
        }

    // Deletions and purges.

    @Test
    fun `ink newer than the deletions brings back the page and its notebook`() = runTest {
        val device = Device()
        val deletedPage = PAGE.copy(updatedAt = 4_000, deletedAt = 4_000)
        val deletedNotebook = NOTEBOOK.copy(updatedAt = 5_000, deletedAt = 5_000)
        device.put(state(deletedNotebook, deletedPage to PageContent(listOf(stroke(0)))))
        val drawn = stroke(1).copy(createdAt = 6_000, updatedAt = 6_000)

        device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0), drawn))))

        assertNull(device.notebook().row.deletedAt)
        assertEquals(deletedPage.copy(deletedAt = null), device.page())
    }

    @Test
    fun `newer ink on a page that only this device has keeps the notebook`() = runTest {
        val device = Device()
        val ink = PageContent(listOf(stroke(1).copy(updatedAt = 6_000)))
        device.put(state(NOTEBOOK, PAGE to ink))

        device.merge(state(NOTEBOOK.copy(updatedAt = 5_000, deletedAt = 5_000)))

        assertNull(device.notebook().row.deletedAt)
    }

    @Test
    fun `a purge mark beats newer ink, and never creates a notebook`() = runTest {
        val device = Device()
        val newer = PageContent(listOf(stroke(0).copy(updatedAt = Long.MAX_VALUE)))
        val copy = state(NOTEBOOK, PAGE to newer)
        val purged = NotebookCopy(copy.row, copy.toCopy().pages, isPurged = true)

        assertEquals(NotebookOutcome.PURGED, device.app.merger.merge(purged).notebook)
        assertNull(device.notebookOrNull())
        assertEquals(setOf(NOTEBOOK.id), device.dao.purged.keys)

        device.dao.purged.clear()
        device.put(copy)
        assertEquals(NotebookOutcome.PURGED, device.app.merger.merge(purged).notebook)
        assertNull(device.notebookOrNull())
        assertEquals(setOf(NOTEBOOK.id), device.dao.purged.keys)
        assertEquals(emptyMap<String, List<Byte>>(), device.fileBytes())
    }

    @Test
    fun `nothing is merged once a purge has started, here or there`() = runTest {
        val copy = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0))))
        val purging = copy.copy(row = NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 0))
        for ((here, there) in listOf(copy to purging, purging to copy)) {
            val device = Device("${here === copy}").apply { put(here) }

            val result = device.merge(there)

            assertEquals(NotebookOutcome.BEING_PURGED, result.notebook)
            assertEquals(here, device.notebook())
        }
    }

    // Pages that cannot be read.

    @Test
    fun `a page unreadable or newer here is left byte for byte, and its notebook stays`() =
        runTest {
            val damaged = encodePageFile(PAGE.id, PageContent(listOf(stroke(0)))).also { it[3]++ }
            for ((bytes, reason) in
                listOf(damaged to ReadOnlyReason.UNREADABLE, newerFile() to NEWER)) {
                val device = Device("$reason")
                device.put(state(NOTEBOOK, PAGE to EMPTY))
                val file = device.pageFile(PAGE)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
                val deleted = PAGE.copy(updatedAt = 9_000, deletedAt = 9_000)

                val result =
                    device.merge(
                        state(
                            NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000),
                            deleted to PageContent(listOf(stroke(1))),
                            otherPage to PageContent(listOf(stroke(2))),
                        ),
                    )

                assertEquals(
                    PageOutcome.NotReadable(reason, isHere = true),
                    result.pages[PAGE.id],
                )
                assertEquals(PageOutcome.Merged, result.pages[otherPage.id])
                assertEquals(NotebookOutcome.DELETION_REFUSED, result.notebook)
                assertFalse(result.isComplete)
                assertArrayEquals(bytes, file.readBytes())
                assertEquals(PAGE, device.page())
                assertEquals(NOTEBOOK, device.notebook().row)
            }
        }

    @Test
    fun `a restore repairs a damaged page, but leaves one from a newer version`() = runTest {
        val local = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0), stroke(2))))
        val copy =
            state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0), stroke(1)), listOf(image(0))))
        val device = Device().apply { put(local) }
        val file = device.pageFile(PAGE)
        val damaged = file.readBytes().also { it[40]++ }
        file.writeBytes(damaged)
        // What the user sees until then.
        assertEquals(ReadOnlyReason.UNREADABLE, device.app.strokes.load(PAGE).readOnly)

        val result = device.app.merger.merge(copy.toCopy(repairsPages = true))

        assertEquals(setOf(PAGE.id), result.repairedPages)
        assertTrue(result.isComplete)
        assertEquals(copy, device.notebook())
        assertArrayEquals(damaged, File("${file.path}.corrupt").readBytes())
        assertEquals(setOf(PageAssetEntity(PAGE.id, image(0).assetHash.value)), device.dao.assets)

        file.writeBytes(newerFile())
        val newer = device.app.merger.merge(copy.toCopy(repairsPages = true))
        assertEquals(PageOutcome.NotReadable(NEWER, isHere = true), newer.pages[PAGE.id])
        assertArrayEquals(newerFile(), file.readBytes())
    }

    @Test
    fun `a page damaged in the copy arrives as it is, only where there is nothing`() = runTest {
        val bytes = byteArrayOf(1, 2, 3)
        val files = listOf(DamagedFile(PageFileKind.PAGE, bytes))
        val copy =
            NotebookCopy(
                NOTEBOOK,
                listOf(PageCopy(PAGE, { files }) { readPageFile(bytes, PAGE.id) }),
            )
        val outcome = PageOutcome.NotReadable(ReadOnlyReason.UNREADABLE, isHere = false)

        val empty = Device("empty")
        repeat(2) {
            assertEquals(outcome, empty.app.merger.merge(copy).pages[PAGE.id])
            assertEquals(PAGE, empty.page())
            assertArrayEquals(bytes, empty.pageFile(PAGE).readBytes())
        }

        val local = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0))))
        val device = Device("other").apply { put(local) }
        assertEquals(outcome, device.app.merger.merge(copy).pages[PAGE.id])
        assertEquals(local, device.notebook())
    }

    @Test
    fun `a notebook that a restore puts in the trash stays there as if deleted now`() = runTest {
        val ink = PAGE to PageContent(listOf(stroke(0)))
        val trashed = NOTEBOOK.copy(updatedAt = 5_000, deletedAt = 5_000)
        val expected = NOTEBOOK.copy(updatedAt = 90_000, deletedAt = 90_000)

        val empty = Device("empty")
        assertTrue(empty.merge(state(trashed, ink), trashedAt = 90_000).isComplete)
        assertEquals(state(expected, ink), empty.notebook())
        // Restored again later: it does not stay longer.
        assertTrue(empty.merge(state(trashed, ink), trashedAt = 99_000).isComplete)
        assertEquals(state(expected, ink), empty.notebook())

        // Unless the next start would delete it.
        val later = 90_000 + TRASH_RETENTION.inWholeMilliseconds
        assertTrue(empty.merge(state(trashed, ink), trashedAt = later).isComplete)
        assertEquals(later, empty.notebook().row.deletedAt)

        val live = Device("live").apply { put(state(NOTEBOOK, ink)) }
        assertTrue(live.merge(state(trashed, ink), trashedAt = 90_000).isComplete)
        assertEquals(state(expected, ink), live.notebook())

        // Its ink is newer than the real date of the deletion.
        val inUse = Device("in use")
        inUse.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0).copy(updatedAt = 6_000)))))
        assertTrue(inUse.merge(state(trashed, ink), trashedAt = 90_000).isComplete)
        assertNull(inUse.notebook().row.deletedAt)
    }

    @Test
    fun `a page unreadable or newer in the copy changes nothing here`() = runTest {
        val local = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0))))
        for ((bytes, reason) in
            listOf(byteArrayOf(1) to ReadOnlyReason.UNREADABLE, newerFile() to NEWER)) {
            val device = Device("$reason").apply { put(local) }
            val files = device.fileBytes()
            val deleted = NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000)
            val pages =
                listOf(PAGE, otherPage).map { page ->
                    PageCopy(page.copy(updatedAt = 9_000)) { readPageFile(bytes, page.id) }
                }

            val result = device.app.merger.merge(NotebookCopy(deleted, pages))

            val outcome = PageOutcome.NotReadable(reason, isHere = false)
            assertEquals(mapOf(PAGE.id to outcome, otherPage.id to outcome), result.pages)
            assertEquals(NotebookOutcome.DELETION_REFUSED, result.notebook)
            assertEquals(local, device.notebook())
            assertEquals(files, device.fileBytes())
        }
    }

    @Test
    fun `a page that fails does not stop the others`() = runTest {
        val device = Device()
        val failure = IOException("offline")
        val copy =
            NotebookCopy(
                NOTEBOOK,
                listOf(
                    PageCopy(PAGE) { throw failure },
                    PageCopy(otherPage) { PageStrokes(listOf(stroke(0))) },
                ),
            )

        val result = device.app.merger.merge(copy)

        assertEquals(PageOutcome.Failed(failure), result.pages[PAGE.id])
        assertEquals(PageOutcome.Merged, result.pages[otherPage.id])
        assertEquals(setOf(otherPage.id), device.notebook().pages.keys)
    }

    @Test
    fun `a page of another notebook is left alone`() = runTest {
        val device = Device()
        val other = NOTEBOOK.copy(id = UUID(0, 5))
        device.put(state(other, PAGE.copy(notebookId = other.id) to EMPTY))

        val result = device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))

        assertEquals(PageOutcome.InAnotherNotebook, result.pages[PAGE.id])
        assertEquals(other.id, device.page().notebookId)
    }

    // On screen.

    @Test
    fun `strokes given to be saved but not on disk yet are kept`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to EMPTY))
        device.app.strokes.save(PAGE, StrokeEdit(added = listOf(stroke(0))))

        device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(1)))))
        device.restart()

        assertEquals(
            listOf(stroke(0), stroke(1)),
            device.notebook().pages.getValue(PAGE.id).content.strokes,
        )
    }

    @Test
    fun `on screen the ink is merged at once, but deletions wait for the end`() = runTest {
        val device = Device()
        val local = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0))))
        device.put(local)
        val ink = FakeOpenInk()
        device.app.openNotebooks.open(NOTEBOOK.id, ink)
        val copy =
            state(
                NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000),
                PAGE.copy(updatedAt = 9_000, deletedAt = 9_000) to
                    PageContent(listOf(stroke(0), stroke(1))),
            )

        val result = device.merge(copy)

        assertEquals(NotebookOutcome.WAITS_FOR_CLOSE, result.notebook)
        assertEquals(PageOutcome.WaitsForClose, result.pages[PAGE.id])
        assertEquals(PAGE, device.page())
        assertEquals(NOTEBOOK, device.notebook().row)
        assertEquals(listOf(PAGE.id), ink.settled)
        assertEquals(PageStrokes(listOf(stroke(0), stroke(1))), ink.shown[PAGE.id])
        val mark = device.app.merger.applyPurgeMark(NOTEBOOK.id)
        assertEquals(NotebookOutcome.WAITS_FOR_CLOSE, mark)
        // Nothing is purged yet: what the user writes meanwhile is still merged.
        assertEquals(emptySet<UUID>(), device.dao.purged.keys)

        device.app.openNotebooks.close(NOTEBOOK.id, ink)
        assertTrue(device.merge(copy).isComplete)
        assertEquals(copy, device.notebook())
    }

    @Test
    fun `a merge cancelled once the ink is saved still shows it`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))
        val ink = FakeOpenInk()
        device.app.openNotebooks.open(NOTEBOOK.id, ink)
        val job = launch {
            device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(1)))))
        }
        device.afterSave = { job.cancel() }

        job.join()

        assertTrue(job.isCancelled)
        assertEquals(PageStrokes(listOf(stroke(0), stroke(1))), ink.shown[PAGE.id])
        assertEquals(ink.shown[PAGE.id], device.app.strokes.load(PAGE))
    }

    @Test
    fun `ink saved without its row is shown too`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))
        val ink = FakeOpenInk()
        device.app.openNotebooks.open(NOTEBOOK.id, ink)
        device.dao.beforeUpdatePage = { throw IOException("full") }
        val moved = PAGE.copy(updatedAt = 9_000)

        val result = device.merge(state(NOTEBOOK, moved to PageContent(listOf(stroke(1)))))

        assertTrue(result.pages[PAGE.id] is PageOutcome.Failed)
        assertEquals(PageStrokes(listOf(stroke(0), stroke(1))), ink.shown[PAGE.id])
    }

    @Test
    fun `the backup of before the removal of an empty page leaves its ink hidden, and tells it`() =
        runTest {
            // Monday's backup is restored, the empty last page is removed on Wednesday.
            val removed = PAGE.copy(updatedAt = 3_000, deletedAt = 3_000)
            val device = Device()
            device.put(state(NOTEBOOK, removed to EMPTY))

            // Then Tuesday's backup, with ink on that page.
            val drawn = stroke(0).copy(createdAt = 2_000, updatedAt = 2_000)
            val result = device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(drawn))))

            assertEquals(mapOf(PAGE.id to setOf(HiddenInk.ON_DELETED_PAGE)), result.hiddenInk)
            assertEquals(removed, device.page())
            assertEquals(listOf(drawn), device.notebook().strokesOf(PAGE))
        }

    @Test
    fun `ink written during the search of the last ink keeps the notebook`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))
        val drawn = stroke(1).copy(createdAt = 9_500, updatedAt = 9_500)
        var isWritten = false
        // The ink was read, the deletion is not written yet.
        device.afterLoad = {
            if (!isWritten) {
                isWritten = true
                device.app.openNotebooks.open(NOTEBOOK.id)
                device.app.openNotebooks.close(NOTEBOOK.id) {
                    device.app.strokes.save(PAGE, StrokeEdit(added = listOf(drawn)))
                }
            }
        }

        val result = device.merge(state(NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000)))

        assertTrue(isWritten)
        assertEquals(NotebookOutcome.MERGED, result.notebook)
        assertNull(device.notebook().row.deletedAt)
    }

    @Test
    fun `a notebook opened while it is purged is only read once it is gone`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))
        val openNotebooks = device.app.openNotebooks
        var pagesOnScreen: Int? = null
        device.beforePurge = {
            openNotebooks.open(NOTEBOOK.id)
            backgroundScope.launch {
                openNotebooks.awaitCleanup(NOTEBOOK.id)
                pagesOnScreen = device.dao.allPages(NOTEBOOK.id).size
            }
            // Long enough for the screen, if it did not wait.
            delay(1_000)
        }

        val outcome = device.app.merger.applyPurgeMark(NOTEBOOK.id)
        runCurrent()

        assertEquals(NotebookOutcome.PURGED, outcome)
        assertEquals(0, pagesOnScreen)
    }

    @Test
    fun `the screen knows each page row before it changes`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to EMPTY))
        val ink = FakeOpenInk()
        device.app.openNotebooks.open(NOTEBOOK.id, ink)
        val moved = PAGE.copy(updatedAt = 9_000, orderKey = FractionalIndex("a5"))
        val seen = mutableListOf<List<Page>>()
        device.dao.beforeUpdatePage = { seen += ink.expected.toList() }
        device.dao.beforeInsertPage = { seen += ink.expected.toList() }

        device.merge(state(NOTEBOOK, moved to EMPTY, otherPage to EMPTY))

        assertEquals(listOf(listOf(moved), listOf(moved, otherPage)), seen)
    }

    @Test
    fun `ink left on a deleted page is told, once it is deleted, and each time`() = runTest {
        val device = Device()
        val ink = PageContent(listOf(stroke(0)))
        device.put(state(NOTEBOOK, PAGE to ink))
        val copy = state(NOTEBOOK, PAGE.copy(updatedAt = 9_000, deletedAt = 9_000) to ink)
        val told = mapOf(PAGE.id to setOf(HiddenInk.ON_DELETED_PAGE))
        val none = emptyMap<UUID, Set<HiddenInk>>()

        device.app.openNotebooks.open(NOTEBOOK.id)
        assertEquals("still on screen", none, device.merge(copy).hiddenInk)
        device.app.openNotebooks.close(NOTEBOOK.id)

        assertEquals(told, device.merge(copy).hiddenInk)
        assertEquals(told, device.merge(copy).hiddenInk)
    }

    @Test
    fun `a rename during the merge is not lost`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK))
        device.dao.beforeWriteNotebook = {
            device.dao.beforeWriteNotebook = {}
            device.dao.notebooks[NOTEBOOK.id] =
                NOTEBOOK.copy(title = "Renamed", updatedAt = 8_000).toEntity()
        }

        device.merge(state(NOTEBOOK.copy(title = "Elsewhere", updatedAt = 7_000)))

        assertEquals("Renamed", device.notebook().row.title)
    }

    @Test
    fun `two pages with the same place keep an order, and a page can still be inserted`() =
        runTest {
            val device = Device()
            val twin = otherPage.copy(orderKey = PAGE.orderKey)
            device.put(state(NOTEBOOK, PAGE to EMPTY))

            device.merge(state(NOTEBOOK, twin to EMPTY))
            val inserted = device.app.repository.insertPageAfter(twin.id).after

            val pages = device.dao.allPages(NOTEBOOK.id).map { it.id }
            assertEquals(listOf(twin.id, PAGE.id, inserted.id), pages)
        }

    // At the same time as the user or the purge. The merge takes a while at each read and write.

    /**
     * Runs [action] at many moments of a merge, then merges again.
     *
     * @param check what must be true then, with the result of the last merge
     */
    private suspend fun TestScope.duringMerge(
        copy: NotebookState = COPY_TO_MERGE,
        action: suspend Device.() -> Unit,
        check: suspend Device.(NotebookMergeResult) -> Unit,
    ) {
        for (startAt in 0L..100L step 5) {
            val device = Device("at$startAt")
            device.put(LOCAL_TO_MERGE)
            device.afterLoad = { delay(10) }
            device.afterSave = { delay(10) }
            val merging = launch { device.merge(copy) }
            delay(startAt)

            device.action()

            merging.join()
            device.app.openNotebooks.awaitCleanup(NOTEBOOK.id)
            device.check(device.merge(copy))
        }
    }

    private fun NotebookState.strokesOf(page: Page) = pages.getValue(page.id).content.strokes

    private suspend fun Device.assertNoInkLost() {
        assertTrue(notebook().strokesOf(PAGE).containsAll(listOf(stroke(0), stroke(1))))
        assertEquals(listOf(stroke(2)), notebook().strokesOf(otherPage))
        assertEquals(listOf(stroke(3)), notebook().strokesOf(LAST_PAGE))
    }

    @Test
    fun `a purge during a merge leaves nothing behind`() = runTest {
        duringMerge(
            action = { app.purge.purgeNotebook(NOTEBOOK.id) },
            check = { result ->
                assertEquals(NotebookOutcome.PURGED, result.notebook)
                assertNull(notebookOrNull())
                assertEquals(emptySet<String>(), fileBytes().keys)
            },
        )
    }

    @Test
    fun `a page duplicated during a merge keeps its ink, and so does its copy`() = runTest {
        var copyId = UUID(0, 0)
        duringMerge(
            action = { copyId = app.repository.duplicatePage(PAGE.id).pageId },
            check = {
                assertNoInkLost()
                val inks = notebook().pages.getValue(copyId).content.strokes.size
                assertTrue("$inks", inks == 1 || inks == 2)
            },
        )
    }

    @Test
    fun `a page moved during a merge stays where the user put it`() = runTest {
        duringMerge(
            action = { app.repository.movePage(PAGE.id, afterPageId = LAST_PAGE.id) },
            check = {
                assertNoInkLost()
                assertEquals(PAGE.id, dao.allPages(NOTEBOOK.id).last().id)
            },
        )
    }

    @Test
    fun `the removal of an empty last page during a merge hides no ink silently`() = runTest {
        duringMerge(
            action = { app.repository.deleteEmptyLastPages(NOTEBOOK.id) },
            check = { result ->
                assertNoInkLost()
                val isDeleted = notebook().pages.getValue(LAST_PAGE.id).page.deletedAt != null
                val isTold = LAST_PAGE.id in result.hiddenInk
                assertEquals(isDeleted, isTold)
            },
        )
    }

    @Test
    fun `a notebook opened, written in and closed during a merge that deletes it stays`() =
        runTest {
            val deleted =
                COPY_TO_MERGE.pages.values.map { (page, content) ->
                    page.copy(updatedAt = 9_000, deletedAt = 9_000) to content
                }
            val copy =
                state(
                    NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000),
                    *deleted.toTypedArray(),
                )
            val drawn = stroke(9).copy(createdAt = 9_500, updatedAt = 9_500)
            duringMerge(
                copy,
                action = {
                    app.openNotebooks.open(NOTEBOOK.id)
                    delay(7)
                    app.strokes.save(PAGE, StrokeEdit(added = listOf(drawn)))
                    app.openNotebooks.close(NOTEBOOK.id)
                },
                check = {
                    assertNoInkLost()
                    assertTrue(drawn in notebook().strokesOf(PAGE))
                    assertNull(notebook().row.deletedAt)
                    assertNull(page().deletedAt)
                },
            )
        }

    // With the ink of a real screen.

    private fun TestScope.open(device: Device): EditorSession {
        val session = testSession(device.app.strokes)
        session.viewport.resize(210, 600, 1.0)
        session.setPages(listOf(PAGE))
        device.app.openNotebooks.open(NOTEBOOK.id, session.ink)
        runCurrent()
        return session
    }

    private fun EditorSession.shown() =
        checkNotNull(ink.pageInk(PAGE.id)).strokes.filter { it.isShown }

    @Test
    fun `a merge waits for the end of an eraser gesture, and keeps what it erased`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0), stroke(1)))))
        val session = open(device)
        session.ink.touches.start()
        val gesture = session.ink.startErasing()
        gesture.erase(PAGE, session.shown().take(1))

        val erasedThere = stroke(1).withDeletedAt(9_000, now = 9_000)
        val copy = PageContent(listOf(stroke(0), erasedThere, stroke(2)))
        val merging = launch { device.merge(state(NOTEBOOK, PAGE to copy)) }
        runCurrent()
        assertFalse(merging.isCompleted)
        assertEquals(listOf(stroke(1)), session.shown().map { it.stroke })

        gesture.finish()
        session.ink.touches.end()
        merging.join()

        assertEquals(listOf(stroke(2)), session.shown().map { it.stroke })
        val saved = device.app.strokes.load(PAGE).strokes
        assertEquals(saved, session.ink.pageInk(PAGE.id)?.strokes?.map { it.stroke })
        session.history.undo { session.ink.apply(it as InkEdit) }
        assertEquals(
            listOf(stroke(0).id, stroke(2).id),
            session.shown().map { it.stroke.id },
        )
    }

    @Test
    fun `a selection goes away with a stroke that a merge deletes, else it stays`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0), stroke(1)))))
        val session = open(device)
        session.selection.select(PAGE, session.shown())

        device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(2)))))
        assertTrue(session.selection.isActive.value)

        val erasedThere = stroke(1).withDeletedAt(9_000, now = 9_000)
        device.merge(state(NOTEBOOK, PAGE to PageContent(listOf(erasedThere))))
        assertFalse(session.selection.isActive.value)
        session.selection.delete()
        assertEquals(listOf(stroke(0), stroke(2)), session.shown().map { it.stroke })
    }

    @Test
    fun `on screen a merge shows the images too, and a selected image follows it`() = runTest {
        val device = Device()
        val here = device.addAsset("here")
        val mine = image(0).copy(assetHash = here)
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(mine))))
        val session = open(device)
        session.images.select(PAGE, mine.id)
        assertEquals(mine, session.images.selected?.image)

        val cropped = mine.copy(updatedAt = 9_000, crop = ImageCrop(0f, 0f, 0.5f, 0.5f))
        val added = image(1).copy(assetHash = here)
        device.merge(state(NOTEBOOK, PAGE to PageContent(emptyList(), listOf(cropped, added))))

        assertEquals(listOf(cropped, added), session.ink.pageInk(PAGE.id)?.images)
        assertEquals(cropped, session.images.selected?.image)
        assertEquals(device.app.strokes.load(PAGE).images, session.ink.pageInk(PAGE.id)?.images)

        val deleted = cropped.copy(updatedAt = 9_500, deletedAt = 9_500)
        device.merge(state(NOTEBOOK, PAGE to PageContent(emptyList(), listOf(deleted))))
        assertNull("gone with its image", session.images.selected)
        assertEquals(listOf(deleted, added), session.ink.pageInk(PAGE.id)?.images)
    }

    @Test
    fun `an image whose asset is missing is merged into a page with its row, and told`() = runTest {
        val device = Device()
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)))))
        val session = open(device)
        val image = image(0)

        val result = device.merge(state(NOTEBOOK, PAGE to PageContent(emptyList(), listOf(image))))

        assertEquals(PageOutcome.Merged, result.pages[PAGE.id])
        assertEquals(setOf(image.assetHash), result.missingAssets)
        assertEquals(setOf(PageAssetEntity(PAGE.id, image.assetHash.value)), device.dao.assets)
        assertEquals(listOf(image), device.app.strokes.load(PAGE).images)
        assertEquals(listOf(image), session.ink.pageInk(PAGE.id)?.images)
        assertEquals(listOf(stroke(0)), session.shown().map { it.stroke })
    }

    @Test
    fun `an asset row that cannot be saved leaves the page as it was, and the next merge ends it`() =
        runTest {
            val device = Device()
            val local = state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(image(0))))
            device.put(local)
            val session = open(device)
            val files = device.fileBytes()
            val copy =
                state(
                    NOTEBOOK,
                    PAGE to PageContent(listOf(stroke(1)), listOf(image(0), image(1))),
                )
            device.failFrom = device.steps

            val result = device.merge(copy)

            assertTrue(result.pages[PAGE.id] is PageOutcome.Failed)
            assertEquals(files, device.fileBytes())
            assertEquals(listOf(image(0)), session.ink.pageInk(PAGE.id)?.images)

            device.failFrom = Int.MAX_VALUE
            assertTrue(device.merge(copy).isComplete)
            assertEquals(listOf(image(0), image(1)), session.ink.pageInk(PAGE.id)?.images)
            assertEquals(listOf(stroke(0), stroke(1)), session.shown().map { it.stroke })
        }

    @Test
    fun `a merge that changes the image being cropped gives the crop up`() = runTest {
        val device = Device()
        val here = device.addAsset("here")
        val mine = image(0).copy(assetHash = here)
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(mine))))
        val session = open(device)
        session.images.select(PAGE, mine.id)
        session.images.startCrop()
        session.images.previewCrop(ImageCrop(0f, 0f, 0.5f, 0.5f))

        val moved = mine.copy(updatedAt = 9_000, centerX = 90_000)
        device.merge(state(NOTEBOOK, PAGE to PageContent(emptyList(), listOf(moved))))

        assertNull(session.images.crop)
        assertFalse(session.images.isCropping.value)
        assertEquals(moved, session.images.selected?.image)
        session.images.finishCrop()
        assertEquals("nothing saved", listOf(moved), device.app.strokes.load(PAGE).images)
    }

    @Test
    fun `a lasso selection goes away with an image that a merge changes`() = runTest {
        val device = Device()
        val here = device.addAsset("here")
        val mine = image(0).copy(assetHash = here)
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(mine))))
        val session = open(device)
        session.selection.select(PAGE, session.shown(), listOf(mine))
        assertTrue(session.selection.isActive.value)

        val locked = mine.copy(updatedAt = 9_000, isLocked = true)
        device.merge(state(NOTEBOOK, PAGE to PageContent(emptyList(), listOf(locked))))

        assertFalse(session.selection.isActive.value)
    }

    @Test
    fun `a merge that brings another paper drops what is selected on that page`() = runTest {
        val device = Device()
        val here = device.addAsset("here")
        val mine = image(0).copy(assetHash = here)
        device.put(state(NOTEBOOK, PAGE to PageContent(listOf(stroke(0)), listOf(mine))))
        val session = open(device)
        session.images.select(PAGE, mine.id)
        val a5 = PAGE.withFormat(PageFormat.A5).copy(updatedAt = 9_000)

        device.merge(state(NOTEBOOK, a5 to PageContent(listOf(stroke(0)), listOf(mine))))
        assertEquals(mine, session.images.selected?.image)
        session.updatePages(listOf(device.page()))

        assertEquals(a5.size, session.pages.single().size)
        assertNull("its limits were those of A4", session.images.selected)

        session.selection.select(a5, session.shown(), listOf(mine))
        session.updatePages(listOf(PAGE))
        assertFalse("the same for the lasso", session.selection.isActive.value)
    }

    private class FakeOpenInk : OpenInk {
        val settled = mutableListOf<UUID>()
        val shown = mutableMapOf<UUID, PageStrokes>()
        val expected = mutableListOf<Page>()

        override fun expectPage(page: Page) {
            expected += page
        }

        override suspend fun awaitSettled(pageId: UUID) {
            settled += pageId
        }

        override suspend fun showMerged(pageId: UUID, content: PageStrokes) {
            shown[pageId] = content
        }
    }

    /** A whole notebook, to compare. */
    private data class NotebookState(val row: Notebook, val pages: Map<UUID, PageState>) {
        fun toCopy(trashedAt: Long? = null, repairsPages: Boolean = false) =
            NotebookCopy(
                row,
                pages.values.map { (page, content) ->
                    PageCopy(page) { PageStrokes(content.strokes, images = content.images) }
                },
                trashedAt = trashedAt,
                repairsPages = repairsPages,
            )
    }

    private fun randomNotebook(random: Random): NotebookState {
        val copies = RandomCopies(random)
        val pages = (1..3).filter { random.nextInt(4) != 0 }.map { copies.pageState(it) }
        return NotebookState(copies.notebook(), pages.associateBy { it.page.id })
    }

    /** What stays when the app is killed, and the [app]. */
    private inner class Device(private val test: TestScope, name: String) {
        val dao = FakeNotebookDao()
        private val files = FailingFileLayer { stepFails() }
        private val root = File(folder.root, name)
        private val notebooks = File(root, "notebooks")
        private val assets = File(root, "assets")

        /** Every write, to a file or to the database, is a step. From [failFrom] on, all fail. */
        var steps = 0
            private set

        var failFrom = Int.MAX_VALUE

        /** During the merges only: the ink of a page was read, or merged. */
        var afterLoad: suspend () -> Unit = {}
        var afterSave: suspend () -> Unit = {}
        var beforePurge: suspend () -> Unit = {}

        init {
            dao.beforeWriteNotebook = ::step
            dao.beforeInsertPage = { step() }
            dao.beforeUpdatePage = ::step
        }

        var app = App()
            private set

        fun restart() {
            app = App()
        }

        private fun stepFails(): Double? = if (steps++ >= failFrom) 0.5 else null

        private fun step() {
            if (stepFails() != null) throw IOException("killed")
        }

        inner class App {
            private val dispatcher = StandardTestDispatcher(test.testScheduler)
            val strokes =
                JournalStrokeRepository(notebooks, dispatcher, files, test.backgroundScope)
            val repository =
                RoomNotebookRepository(dao, DeviceIdStore(MemoryPreferences()), strokes)
            private val assetRepository =
                FileAssetRepository(assets, notebooks, PageAssetDao(), dispatcher, files)
            val openNotebooks = OpenNotebooks(repository, test.backgroundScope)
            private val mergedStrokes =
                object : StrokeRepository by strokes {
                    override suspend fun load(page: Page) = strokes.load(page).also { afterLoad() }

                    override suspend fun merge(page: Page, copy: PageStrokes) =
                        strokes.merge(page, copy).also { afterSave() }
                }
            val purge =
                RoomTrashPurge(
                    PurgeDao(),
                    strokes,
                    File(root, "thumbnails"),
                    assetRepository,
                    dispatcher,
                )
            val merger =
                RoomNotebookMerger(
                    dao,
                    repository,
                    mergedStrokes,
                    assetRepository,
                    purge,
                    openNotebooks,
                    main = dispatcher,
                    dispatcher = dispatcher,
                )
        }

        suspend fun merge(copy: NotebookState, trashedAt: Long? = null): NotebookMergeResult =
            app.merger.merge(copy.toCopy(trashedAt))

        /** As if it had been made on this device. */
        suspend fun put(state: NotebookState) {
            dao.notebooks[state.row.id] = state.row.toEntity()
            for ((page, content) in state.pages.values) {
                dao.pages.value += page.id to page.toEntity()
                if (content != EMPTY) {
                    app.strokes.saveNewPage(page, content.strokes, content.images)
                }
            }
        }

        suspend fun notebook(): NotebookState = checkNotNull(notebookOrNull())

        suspend fun notebookOrNull(): NotebookState? {
            val row = dao.notebooks[NOTEBOOK.id]?.toModel() ?: return null
            val pages =
                dao.allPages(row.id).map { entity ->
                    val page = entity.toModel()
                    val content = app.strokes.load(page)
                    PageState(page, PageContent(content.strokes, content.images))
                }
            return NotebookState(row, pages.associateBy { it.page.id })
        }

        fun page(): Page = dao.pages.value.getValue(PAGE.id).toModel()

        fun pageFile(page: Page) = File(notebooks, "${page.notebookId}/${page.id}.pb")

        fun fileBytes(): Map<String, List<Byte>> =
            notebooks
                .walk()
                .filter { it.isFile }
                .associate { it.path to it.readBytes().toList() + it.lastModified().toByte() }

        suspend fun addAsset(text: String) =
            FileAssetRepository(assets, notebooks, PageAssetDao()).import({
                text.byteInputStream()
            }) {
                it
            }

        private inner class PageAssetDao : AssetDao {
            override suspend fun insert(pageAsset: PageAssetEntity) {
                step()
                dao.assets += pageAsset
            }

            override suspend fun isUsed(hash: String) = dao.assets.any { it.hash == hash }

            override suspend fun notebookIds() = dao.notebooks.keys.toList()
        }

        private inner class PurgeDao : TrashDao by FakeTrashDao(dao) {
            private val rows = FakeTrashDao(dao)

            override suspend fun startPurgeOf(id: UUID, now: Long) {
                beforePurge()
                rows.startPurgeOf(id, now)
            }
        }
    }

    private fun TestScope.Device(name: String = "device") = Device(this, name)

    private companion object {
        val EMPTY = PageContent(emptyList())
        val NEWER = ReadOnlyReason.NEWER_VERSION
        val OTHER_PAGE = PAGE.copy(id = UUID(0x6000, 9), orderKey = FractionalIndex("a1"))
        val LAST_PAGE = PAGE.copy(id = UUID(0x6000, 10), orderKey = FractionalIndex("a2"))

        val LOCAL_TO_MERGE =
            state(
                NOTEBOOK,
                PAGE to PageContent(listOf(stroke(0))),
                LAST_PAGE to EMPTY,
            )
        val COPY_TO_MERGE =
            state(
                NOTEBOOK.copy(title = "Elsewhere", updatedAt = 8_000),
                PAGE.copy(updatedAt = 8_000) to PageContent(listOf(stroke(1))),
                OTHER_PAGE to PageContent(listOf(stroke(2))),
                LAST_PAGE to PageContent(listOf(stroke(3))),
            )

        private fun state(row: Notebook, vararg pages: Pair<Page, PageContent>) =
            NotebookState(row, pages.associate { (page, ink) -> page.id to PageState(page, ink) })

        /** The page file of a version that does not exist yet. */
        fun newerFile(): ByteArray =
            withFooter(
                PageFile(schema_version = 99).encode(),
            )
    }
}
