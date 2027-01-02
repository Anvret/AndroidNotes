package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.BackupStep
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.PageFileKind
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.TRASH_RETENTION
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.encodeRecords
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.readPageFile
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Notebook
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** From one device to another, or to the same one later, through a real backup file. */
class BackupRoundTripTest {
    @get:Rule val folder = TemporaryFolder()

    // On an empty app.

    @Test
    fun `an empty app gets the same notebooks and ink, and again changes nothing`() = runTest {
        val random = Random(88)
        repeat(12) { case ->
            val from = device("$case-from")
            val assets = listOf(from.addAsset("first"), from.addAsset("second"))
            val notebooks = RandomNotebooks(random, assets).notebooks(6)
            from.put(*notebooks.toTypedArray())
            val backup = from.backUp()

            val to = device("$case-to")
            to.now = 5_000_000
            val report = to.restore(backup)

            assertEquals("case $case", 6, report.notebookCount)
            assertNull(report.incomplete)
            assertEquals(emptyList<BackupNote>(), report.notes)
            // Or at its deletion in the backup, if it is later.
            val expected = notebooks.map {
                it.inTrashSince(maxOf(5_000_000, it.notebook.deletedAt ?: 0))
            }
            assertEquals(expected.associateBy { it.notebook.id }, to.content())
            for (hash in assetsOf(notebooks)) assertTrue(to.assetFile(hash).isFile)
            assertEquals(assetRowsOf(notebooks), to.dao.assets)

            val steps = to.steps
            assertEquals(emptyList<BackupNote>(), to.restore(backup).notes)
            assertEquals(expected.associateBy { it.notebook.id }, to.content())
            // The check, then the assets, which could be damaged, and their rows.
            assertTrue(to.steps - steps < 100)
        }
    }

    @Test
    fun `an old notebook of the trash is not purged at the start after the restore`() = runTest {
        val from = device("from")
        from.put(notebook(NOTEBOOK.copy(deletedAt = 2_000, updatedAt = 2_000), stroke(0)))
        val backup = from.backUp()

        val to = device("to")
        to.now = 2_000 + 3 * TRASH_RETENTION.inWholeMilliseconds
        to.restore(backup)
        to.restart()
        to.app.purge.purgeExpired()

        assertEquals(listOf(stroke(0)), to.inkOf(PAGE))
        assertEquals(to.now, to.dao.notebooks.getValue(NOTEBOOK.id).deletedAt)
    }

    @Test
    fun `a notebook put in the trash by a backup of a clock ahead stays there`() = runTest {
        val from = device("from")
        from.now = 9_000_000
        val late = stroke(0).copy(createdAt = 8_000_000, updatedAt = 8_000_000)
        val deleted = NOTEBOOK.copy(updatedAt = 8_500_000, deletedAt = 8_500_000)
        from.put(notebook(deleted, late))
        val backup = from.backUp()
        val to = device("to")
        to.now = 2_000_000
        to.put(notebook(NOTEBOOK, stroke(0)))

        repeat(2) {
            to.restore(backup)

            val row = to.dao.notebooks.getValue(NOTEBOOK.id)
            assertEquals("restore $it", 9_000_000L, row.deletedAt)
            assertEquals(listOf(late), to.inkOf(PAGE))
        }
    }

    @Test
    fun `a notebook purged in the same run comes back as a copy, and keeps what is written`() =
        runTest {
            val device = device()
            device.put(notebook(NOTEBOOK, stroke(0)))
            val backup = device.backUp()
            device.dao.delete(NOTEBOOK.id, now = 5_000)
            device.app.purge.emptyTrash()
            assertTrue(device.content().isEmpty())

            assertEquals(
                listOf(BackupNote(BackupNoteKind.BACK_AS_COPY, "Maths")),
                device.restore(backup).notes,
            )
            val copy = device.content().values.single()
            assertTrue(copy.notebook.id != NOTEBOOK.id)
            val (page, ink) = copy.pages.values.single()
            assertEquals(listOf(stroke(0).points), ink.strokes.map { it.points })
            device.app.strokes.save(page, StrokeEdit(added = listOf(stroke(1))))
            device.app.strokes.loadForBackup(page)
            testScheduler.runCurrent()
            device.restart()

            assertEquals(ink.strokes + stroke(1), device.inkOf(page))
        }

    // Over existing notebooks.

    @Test
    fun `newer changes stay, and what is missing comes back`() = runTest {
        val device = device()
        val second = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        device.put(notebook(NOTEBOOK, PAGE to listOf(stroke(0), stroke(1)), second to listOf()))
        val backup = device.backUp()
        val erased = stroke(0).withDeletedAt(9_000, now = 9_000)
        val renamed = NOTEBOOK.copy(title = "New", updatedAt = 9_000)
        val later = device("later")
        later.put(notebook(renamed, PAGE to listOf(erased, stroke(2))))

        assertEquals(emptyList<BackupNote>(), later.restore(backup).notes)

        assertEquals(renamed, later.content().getValue(NOTEBOOK.id).notebook)
        assertEquals(listOf(erased, stroke(1), stroke(2)), later.inkOf(PAGE))
        assertEquals(setOf(PAGE.id, second.id), later.dao.pages.value.keys)
    }

    @Test
    fun `a notebook deleted since comes back as one copy, however many times it is restored`() =
        runTest {
            val device = device()
            val hash = device.addAsset("photo")
            val picture = image(0).copy(assetHash = hash)
            val content =
                NotebookContent(
                    NOTEBOOK,
                    mapOf(
                        PAGE.id to
                            (PAGE to PageStrokes(listOf(stroke(0)), images = listOf(picture))),
                    ),
                )
            device.put(content)
            val backup = device.backUp()
            device.dao.delete(NOTEBOOK.id, now = 9_000)
            val trashed = device.content()

            assertEquals(
                listOf(BackupNote(BackupNoteKind.BACK_AS_COPY, "Maths")),
                device.restore(backup).notes,
            )

            val restored = device.content()
            assertEquals(trashed.getValue(NOTEBOOK.id), restored[NOTEBOOK.id])
            val copy = (restored - NOTEBOOK.id).values.single()
            assertEquals(NOTEBOOK.copy(id = copy.notebook.id), copy.notebook)
            val (page, ink) = copy.pages.values.single()
            assertEquals(PAGE.copy(id = page.id, notebookId = copy.notebook.id), page)
            assertEquals(stroke(0).copy(id = ink.strokes.single().id), ink.strokes.single())
            assertEquals(picture.copy(id = ink.images.single().id), ink.images.single())
            val ids = listOf(page.id, ink.strokes.single().id, ink.images.single().id)
            assertTrue(ids.none { it in setOf(PAGE.id, stroke(0).id, image(0).id) })
            assertTrue(PageAssetEntity(page.id, hash.value) in device.dao.assets)

            // Even once the first one is deleted for good.
            device.restore(backup)
            assertEquals(restored, device.content())
            device.app.purge.emptyTrash()
            device.restore(backup)
            assertEquals(setOf(copy.notebook.id), device.content().keys)

            // The copies are deleted too, in the trash or for good: another one each time.
            val seen = mutableSetOf(NOTEBOOK.id, copy.notebook.id)
            var last = copy.notebook.id
            for (isPurged in listOf(false, true, true, false)) {
                device.dao.delete(last, now = 10_000)
                if (isPurged) device.app.purge.emptyTrash()
                repeat(2) { device.restore(backup) }

                val new = device.content().values.single { it.notebook.deletedAt == null }
                last = new.notebook.id
                assertTrue(seen.add(last))
                val newInk = new.pages.values.single().second
                assertEquals(listOf(stroke(0).points), newInk.strokes.map { it.points })
                assertEquals(listOf(hash), newInk.images.map { it.assetHash })
                assertTrue(device.assetFile(hash).isFile)
            }
            assertTrue(device.content().keys.none { it in device.dao.purged })
        }

    @Test
    fun `a copy and its original of the same backup are never mixed`() {
        val trashed = DeviceNotebooks(mapOf(NOTEBOOK.id to NotebookPresence.TRASHED))
        val copyId = restoredId(NOTEBOOK, trashed, setOf())
        val device = DeviceNotebooks(trashed.present + (copyId to NotebookPresence.LIVE))

        assertEquals(copyId, restoredId(NOTEBOOK, device, setOf(NOTEBOOK.id)))
        val other = restoredId(NOTEBOOK, device, setOf(NOTEBOOK.id, copyId))
        assertTrue(other !in device.present)
        // In the trash in the backup too: nothing was deleted since.
        assertEquals(NOTEBOOK.id, restoredId(NOTEBOOK.copy(deletedAt = 5), device, setOf()))
        // Both purged since, and whatever the backup that has them.
        val purged = DeviceNotebooks(mapOf(), setOf(NOTEBOOK.id, copyId))
        val ids = setOf(NOTEBOOK.id, copyId)
        for (inBackup in listOf(ids, setOf())) {
            val copies = ids.map { restoredId(NOTEBOOK.copy(id = it), purged, inBackup) }
            assertEquals(2, (copies - ids).toSet().size)
        }
    }

    @Test
    fun `on a new install, a notebook keeps its ID even if its copy came first`() = runTest {
        // A, deleted for good and restored: the device has only its copy.
        val old = device("old")
        old.put(notebook(NOTEBOOK, stroke(0)))
        val withOriginal = old.backUp()
        old.app.purge.purgeNotebook(NOTEBOOK.id)
        old.restore(withOriginal)
        val copyId = old.content().keys.single()
        assertTrue(copyId != NOTEBOOK.id)
        val withCopy = old.backUp()

        val backups = listOf(withOriginal, withCopy)
        for ((name, order) in listOf("a" to backups, "b" to backups.reversed())) {
            var step = 0
            while (true) {
                val new = device("new-$name-$step")
                new.restore(order[0])
                new.failFrom = new.steps + step
                runCatching { new.restore(order[1]) }
                val isKilled = new.steps >= new.failFrom
                new.restart()

                repeat(2) {
                    for (backup in order.reversed()) {
                        assertEquals(emptyList<BackupNote>(), new.restore(backup).notes)
                    }
                }

                val content = new.content()
                assertEquals("$name at $step", setOf(NOTEBOOK.id, copyId), content.keys)
                for (each in content.values) {
                    val ink = each.pages.values.single().second
                    assertEquals(listOf(stroke(0).points), ink.pointsOf())
                }
                if (!isKilled) break
                step++
            }
            assertTrue("$step steps", step >= 3)
        }
    }

    @Test
    fun `after many copies deleted for good, the last one is still found`() {
        val purged = HashSet<UUID>()
        repeat(40) {
            purged += restoredId(NOTEBOOK, DeviceNotebooks(mapOf(), purged), setOf())
        }
        assertEquals(40, purged.size)
        val last = restoredId(NOTEBOOK, DeviceNotebooks(mapOf(), purged), setOf())
        val device = DeviceNotebooks(mapOf(last to NotebookPresence.LIVE), purged)
        assertEquals(last, restoredId(NOTEBOOK, device, setOf()))
    }

    @Test
    fun `a notebook of the trash, purged since, comes back in the trash as one copy`() = runTest {
        val device = device()
        device.put(notebook(NOTEBOOK.copy(updatedAt = 2_000, deletedAt = 2_000), stroke(0)))
        val backup = device.backUp()
        device.app.purge.emptyTrash()

        repeat(2) { assertEquals(emptyList<BackupNote>(), device.restore(backup).notes) }

        val copy = device.content().values.single()
        assertTrue(copy.notebook.id != NOTEBOOK.id)
        assertEquals(device.now, copy.notebook.deletedAt)
        assertEquals(1, copy.pages.values.single().second.strokes.size)
    }

    @Test
    fun `a newer backup with the notebook in the trash leaves its copy in the library`() = runTest {
        val device = device()
        device.put(notebook(NOTEBOOK, stroke(0)))
        val whenLive = device.backUp()
        device.dao.delete(NOTEBOOK.id, now = 9_000)
        val whenTrashed = device.backUp()
        device.app.purge.emptyTrash()
        device.restore(whenLive)
        val copy = device.content()

        device.restore(whenTrashed)

        assertEquals(copy.keys, device.content().keys)
        assertNull(device.content().values.single().notebook.deletedAt)
    }

    @Test
    fun `a purge that version 1 started does not stop the restore`() = runTest {
        for (deletedAt in listOf(null, 5_000L)) {
            val from = device("from-$deletedAt")
            from.put(notebook(NOTEBOOK.copy(deletedAt = deletedAt), stroke(0)))
            val backup = from.backUp()
            val to = device("to-$deletedAt")
            // No mark, and the purge of the start has not run yet.
            to.put(notebook(NOTEBOOK.copy(deletedAt = 0), stroke(0)))

            to.restore(backup)
            to.app.purge.purgeExpired()
            to.restore(backup)

            val copy = to.content().values.single()
            assertTrue(copy.notebook.id != NOTEBOOK.id)
            assertEquals(deletedAt == null, copy.notebook.deletedAt == null)
            assertEquals(1, copy.pages.values.single().second.strokes.size)
        }
    }

    @Test
    fun `a page damaged here is repaired by the backup`() = runTest {
        val device = device()
        device.put(notebook(NOTEBOOK, stroke(0)))
        val backup = device.backUp()
        val file = device.pageFile(PAGE)
        val damaged = file.readBytes().also { it[20]++ }
        file.writeBytes(damaged)

        assertEquals(
            listOf(BackupNote(BackupNoteKind.REPAIRED_PAGES, "Maths")),
            device.restore(backup).notes,
        )

        assertEquals(listOf(stroke(0)), device.inkOf(PAGE))
        assertArrayEquals(damaged, File("${file.path}.corrupt").readBytes())
    }

    @Test
    fun `a page damaged before the backup is told twice, and stays as it is`() = runTest {
        val from = device("from")
        val cut = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        from.put(notebook(NOTEBOOK, PAGE to listOf(stroke(0)), cut to listOf()))
        val damaged = from.pageFile(PAGE).readBytes().also { it[20]++ }
        from.pageFile(PAGE).writeBytes(damaged)
        val journal =
            encodeRecords(listOf(StrokeEdit(listOf(stroke(1))), StrokeEdit(listOf(stroke(2)))))
        journal[journal.size - 1]++
        File(from.pageFile(cut).path.removeSuffix("pb") + "journal").writeBytes(journal)

        val backups = MemoryFolder()
        val created = from.app.creator.create(backups, isAutomatic = false) {}
        assertEquals(
            listOf(BackupNote(BackupNoteKind.SAVED_AS_DAMAGED, "Maths", 2)),
            created.report.notes,
        )
        val backup = backups.files.values.single()

        val to = device("to")
        assertEquals(
            listOf(BackupNote(BackupNoteKind.DAMAGED_IN_BACKUP, "Maths", 2)),
            to.restore(backup).notes,
        )
        assertArrayEquals(damaged, to.pageFile(PAGE).readBytes())
        assertEquals(ReadOnlyReason.UNREADABLE, to.app.strokes.load(PAGE).readOnly)
        assertEquals(listOf(stroke(1)), to.inkOf(cut))
        // Nothing of the damaged journal is lost.
        val entries = BackupEntries({ backup.inputStream() }, checked(backup).manifest) {}
        assertArrayEquals(
            journal,
            entries.read(damagedPageEntry(cut.id, PageFileKind.JOURNAL)),
        )
    }

    @Test
    fun `what does not show again is told, but not what the backup already hid`() = runTest {
        val a5 = PAGE.withFormat(PageFormat.A5)
        val far =
            stroke(0, points = StrokePoints(intArrayOf(200_000), intArrayOf(9), intArrayOf(0)))
        val gone = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        val goneBefore = gone.copy(id = UUID(1, 3), updatedAt = 3_000, deletedAt = 3_000)
        val from = device("from")
        from.put(
            notebook(
                NOTEBOOK,
                PAGE to listOf(far),
                gone to listOf(stroke(1)),
                goneBefore to listOf(stroke(1)),
            ),
        )
        val backup = from.backUp()
        val to = device("to")
        to.put(
            notebook(
                NOTEBOOK,
                a5.copy(updatedAt = 5_000) to listOf(),
                gone.copy(updatedAt = 5_000, deletedAt = 5_000) to listOf(stroke(1)),
                goneBefore to listOf(stroke(1)),
            ),
        )

        val notes =
            listOf(
                BackupNote(BackupNoteKind.STILL_DELETED_PAGES, "Maths"),
                BackupNote(BackupNoteKind.CUT_PAGES, "Maths"),
            )
        repeat(2) { assertEquals(notes, to.restore(backup).notes) }
        assertEquals(listOf(far), to.inkOf(PAGE))
    }

    @Test
    fun `a missing or damaged image is told, and never stops the ink`() = runTest {
        val from = device("from")
        val missing = from.addAsset("missing")
        val damaged = from.addAsset("damaged")
        val images =
            listOf(missing, damaged).mapIndexed { n, hash -> image(n).copy(assetHash = hash) }
        val ink = PageStrokes(listOf(stroke(0)), images = images)
        from.put(NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))))
        from.assetFile(missing).delete()
        from.assetFile(damaged).writeText("something else")

        val backups = MemoryFolder()
        val created = from.app.creator.create(backups, isAutomatic = false) {}
        val notes = listOf(BackupNote(BackupNoteKind.MISSING_ASSETS, "Maths", 2))
        assertEquals(notes, created.report.notes)

        val to = device("to")
        assertEquals(notes, to.restore(backups.files.values.single()).notes)
        assertEquals(ink, to.app.strokes.load(PAGE))
        assertNull(to.app.assets.find(damaged))
    }

    @Test
    fun `a deletion refused because ink cannot be read is told`() = runTest {
        val from = device("from")
        from.put(notebook(NOTEBOOK.copy(updatedAt = 9_000, deletedAt = 9_000), stroke(0)))
        val backup = from.backUp()
        val to = device("to")
        val onlyHere = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        to.put(notebook(NOTEBOOK, PAGE to listOf(stroke(0)), onlyHere to listOf(stroke(1))))
        to.pageFile(onlyHere).writeBytes(to.pageFile(onlyHere).readBytes().also { it[20]++ })

        assertEquals(
            listOf(BackupNote(BackupNoteKind.DELETION_REFUSED, "Maths")),
            to.restore(backup).notes,
        )
        assertNull(to.dao.notebooks.getValue(NOTEBOOK.id).deletedAt)
    }

    @Test
    fun `a page whose files were lost in the backup keeps its place and its source`() = runTest {
        val from = device("from")
        val hash = from.addAsset("a pdf")
        val imported = PAGE.copy(source = PageSource(hash, PageSourceKind.PDF, 0))
        from.put(notebook(NOTEBOOK, imported to listOf(stroke(0))))
        from.files.unreadable = setOf(from.pageFile(imported))
        val backup = from.backUp()

        val to = device("to")
        val notes = to.restore(backup).notes
        to.app.assets.deleteUnused()

        assertEquals(listOf(BackupNote(BackupNoteKind.DAMAGED_IN_BACKUP, "Maths")), notes)
        assertEquals(imported, to.content().getValue(NOTEBOOK.id).pages.getValue(PAGE.id).first)
        assertTrue(to.assetFile(hash).isFile)
    }

    @Test
    fun `the images of a damaged page are restored and kept for its repair`() = runTest {
        val from = device("from")
        from.put(notebook(NOTEBOOK, stroke(0)))
        val hash = from.addAsset("photo", PAGE)
        from.pageFile(PAGE).writeBytes(from.pageFile(PAGE).readBytes().also { it[20]++ })
        val backup = from.backUp()

        val to = device("to")
        to.restore(backup)
        to.app.assets.deleteUnused()

        assertTrue(PageAssetEntity(PAGE.id, hash.value) in to.dao.assets)
        assertTrue(to.assetFile(hash).isFile)
    }

    @Test
    fun `a missing image that no page shows is not told`() = runTest {
        val from = device("from")
        val hash = from.addAsset("photo")
        val removed = image(0).copy(assetHash = hash, updatedAt = 2_000, deletedAt = 2_000)
        val ink = PageStrokes(listOf(stroke(0)), images = listOf(removed))
        from.put(NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))))
        from.assetFile(hash).delete()
        val backup = from.backUp()

        val to = device("to")

        assertEquals(emptyList<BackupNote>(), to.restore(backup).notes)
        assertEquals(ink, to.app.strokes.load(PAGE))
        assertTrue(PageAssetEntity(PAGE.id, hash.value) in to.dao.assets)
    }

    @Test
    fun `a notebook open during the restore gets its ink, but is not put in the trash`() = runTest {
        val from = device("from")
        from.put(
            notebook(NOTEBOOK.copy(deletedAt = 9_000, updatedAt = 9_000), stroke(0), stroke(1)),
        )
        val backup = from.backUp()
        val to = device("to")
        to.put(notebook(NOTEBOOK, stroke(0)))
        to.app.openNotebooks.open(NOTEBOOK.id)

        assertEquals(
            listOf(BackupNote(BackupNoteKind.WAITS_FOR_CLOSE, "Maths")),
            to.restore(backup).notes,
        )
        assertEquals(listOf(stroke(0), stroke(1)), to.inkOf(PAGE))
        assertNull(to.content().getValue(NOTEBOOK.id).notebook.deletedAt)

        to.app.openNotebooks.close(NOTEBOOK.id)
        assertEquals(
            listOf(BackupNote(BackupNoteKind.MOVED_TO_TRASH, "Maths")),
            to.restore(backup).notes,
        )
        assertEquals(to.now, to.content().getValue(NOTEBOOK.id).notebook.deletedAt)
    }

    // Interruptions.

    @Test
    fun `a restore killed at any step loses nothing, and the next one ends it`() = runTest {
        val from = device("from")
        val hash = from.addAsset("photo")
        val second = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        val other = NOTEBOOK.copy(id = UUID(2, 1), title = "Trashed since")
        val otherPage = PAGE.copy(id = UUID(2, 2), notebookId = other.id)
        val third = NOTEBOOK.copy(id = UUID(3, 1), deletedAt = 1_500, updatedAt = 1_500)
        val thirdPage = PAGE.copy(id = UUID(3, 2), notebookId = third.id)
        val picture = image(0).copy(assetHash = hash)
        val pageInk = PageStrokes(listOf(stroke(0), stroke(1)), images = listOf(picture))
        from.put(
            NotebookContent(
                NOTEBOOK,
                mapOf(
                    PAGE.id to (PAGE to pageInk),
                    second.id to (second to PageStrokes(listOf(stroke(3)))),
                ),
            ),
            notebook(other, otherPage to listOf(stroke(4))),
            notebook(third, thirdPage to listOf(stroke(5))),
        )
        val backup = from.backUp()

        suspend fun start(name: String) =
            device(name).also {
                it.put(
                    notebook(NOTEBOOK, PAGE to listOf(stroke(0), stroke(2))),
                    notebook(
                        other.copy(deletedAt = 9_000, updatedAt = 9_000),
                        otherPage to listOf(stroke(4)),
                    ),
                )
                // The first page is damaged, and has newer ink in its journal.
                val file = it.pageFile(PAGE)
                file.writeBytes(file.readBytes().also { bytes -> bytes[20]++ })
                File(file.path.removeSuffix("pb") + "journal")
                    .writeBytes(encodeRecords(listOf(StrokeEdit(listOf(stroke(6))))))
            }
        val whole = start("whole")
        whole.restore(backup)
        val expected = whole.content()
        assertEquals(4, expected.size)
        val firstPage = expected.getValue(NOTEBOOK.id).pages.getValue(PAGE.id).second
        assertEquals(listOf(stroke(0), stroke(1), stroke(6)), firstPage.strokes)

        var step = 0
        while (true) {
            val device = start("killed-$step")
            device.failFrom = device.steps + step
            val result = runCatching { device.restore(backup) }
            val isKilled = device.steps >= device.failFrom
            device.restart()
            // The purge of the start, before the user tries again.
            device.app.purge.purgeExpired()
            assertNotNull(device.content()[NOTEBOOK.id])
            device.restore(backup)

            assertEquals("killed at $step", expected, device.content())
            assertEquals("killed at $step", whole.dao.assets, device.dao.assets)
            assertTrue(device.assetFile(hash).isFile)
            if (!isKilled) {
                assertNull(result.getOrThrow().incomplete)
                break
            }
            step++
        }
        assertTrue("$step steps", step > 20)
    }

    @Test
    fun `a purge during the restore takes nothing that the backup brings back`() = runTest {
        val from = device("from")
        val hash = from.addAsset("photo")
        val ink = PageStrokes(listOf(stroke(0)), images = listOf(image(0).copy(assetHash = hash)))
        val trashed =
            NOTEBOOK.copy(id = UUID(2, 1), title = "Old", updatedAt = 2_000, deletedAt = 2_000)
        val trashedPage = PAGE.copy(id = UUID(2, 2), notebookId = trashed.id)
        from.put(
            NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))),
            notebook(trashed, trashedPage to listOf(stroke(1))),
        )
        val backup = from.backUp()
        val to = device("to")

        var purge: Job? = null
        to.restore(backup) {
            if (it.step == BackupStep.RESTORING_PAGES && purge == null) {
                purge = launch {
                    to.app.purge.emptyTrash()
                    to.app.assets.deleteUnused()
                }
            }
        }
        checkNotNull(purge).join()
        to.app.assets.deleteUnused()

        assertEquals(ink, to.app.strokes.load(PAGE))
        assertTrue(to.assetFile(hash).isFile)
        // What the purge took from the trash comes back with the next restore.
        to.restore(backup)
        val back = (to.content() - NOTEBOOK.id).values.single()
        assertEquals(listOf(stroke(1).points), back.pages.values.single().second.pointsOf())
    }

    @Test
    fun `a notebook purged while it is restored comes back as a copy at once`() = runTest {
        val second = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        for (purgeAt in 0L..2L) {
            val from = device("from-$purgeAt")
            from.put(
                notebook(NOTEBOOK, PAGE to listOf(stroke(0)), second to listOf(stroke(1))),
            )
            val backup = from.backUp()
            val to = device("to-$purgeAt")
            to.put(notebook(NOTEBOOK, stroke(0)))

            val pagesDone = mutableListOf<Long>()
            var purge: Job? = null
            val report =
                to.restore(backup) {
                    if (it.step == BackupStep.RESTORING_PAGES) pagesDone += it.done
                    val isNow =
                        if (purgeAt == 0L) it.step == BackupStep.CHECKING
                        else it.step == BackupStep.RESTORING_PAGES && it.done == purgeAt - 1
                    if (isNow && purge == null) {
                        purge = launch { to.app.purge.purgeNotebook(NOTEBOOK.id) }
                    }
                }
            checkNotNull(purge).join()

            val message = "purge at $purgeAt"
            assertNull(message, report.incomplete)
            assertTrue(message, pagesDone.all { it < 2 })
            to.restore(backup)
            val copy = to.content().values.single()
            assertEquals(message, 2, copy.pages.size)
            assertEquals(
                message,
                setOf(stroke(0).points, stroke(1).points),
                copy.pages.values.flatMap { it.second.pointsOf() }.toSet(),
            )
            assertEquals(message, setOf(NOTEBOOK.id), to.dao.purged.keys)
            assertEquals(message, copy.notebook.id != NOTEBOOK.id, true)
        }
    }

    @Test
    fun `a purge killed at any step never leaves a notebook gone without its mark`() = runTest {
        var step = 0
        while (true) {
            val device = device("purge-$step")
            device.put(notebook(NOTEBOOK, stroke(0)))
            val backup = device.backUp()
            device.dao.delete(NOTEBOOK.id, now = 9_000)
            device.failFrom = device.steps + step
            runCatching { device.app.purge.emptyTrash() }
            val isKilled = device.steps >= device.failFrom
            device.restart()

            val row = device.dao.notebooks[NOTEBOOK.id]
            val isStarted = row == null || row.deletedAt == 0L
            assertEquals("killed at $step", isStarted, NOTEBOOK.id in device.dao.purged)
            // Before, then after the purge of the start.
            device.restore(backup)
            device.app.purge.purgeExpired()
            device.restore(backup)

            val live = device.content().values.single { it.notebook.deletedAt == null }
            assertTrue("killed at $step", live.notebook.id != NOTEBOOK.id)
            assertEquals(
                listOf(stroke(0).points),
                live.pages.values.single().second.pointsOf(),
            )
            assertEquals("killed at $step", if (isStarted) 1 else 2, device.content().size)
            if (!isKilled) break
            step++
        }
        assertTrue("$step steps", step >= 5)
    }

    @Test
    fun `a restore interrupted, then resumed after a purge, ends with one copy`() = runTest {
        val from = device("from")
        val second = PAGE.copy(id = UUID(1, 2), orderKey = FractionalIndex("a1"))
        from.put(notebook(NOTEBOOK, PAGE to listOf(stroke(0)), second to listOf(stroke(1))))
        val backup = from.backUp()
        // First on its own IDs, then on those of its copy, purged too.
        for (isCopy in listOf(false, true)) {
            var step = 0
            while (true) {
                val device = device("resumed-$isCopy-$step")
                if (isCopy) device.app.purge.purgeNotebook(NOTEBOOK.id)
                device.failFrom = device.steps + step
                runCatching { device.restore(backup) }
                val isKilled = device.steps >= device.failFrom
                device.restart()
                val before = device.content().keys
                before.forEach { device.dao.delete(it, now = 9_000) }
                device.app.purge.emptyTrash()

                repeat(2) { device.restore(backup) }

                val message = "$isCopy, killed at $step"
                val copy = device.content().values.single()
                assertTrue(message, copy.notebook.id !in before)
                assertNull(message, copy.notebook.deletedAt)
                assertEquals(message, 2, copy.pages.size)
                assertEquals(
                    message,
                    setOf(stroke(0).points, stroke(1).points),
                    copy.pages.values.flatMap { it.second.pointsOf() }.toSet(),
                )
                if (!isKilled) break
                step++
            }
            assertTrue("$step steps", step >= 5)
        }
    }

    private fun PageStrokes.pointsOf() = strokes.map { it.points }

    @Test
    fun `a full disk is told, and what is restored stays`() = runTest {
        val from = device("from")
        val hash = from.addAsset("photo")
        val picture = image(0).copy(assetHash = hash)
        val ink = PageStrokes(listOf(stroke(0)), images = listOf(picture))
        from.put(NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))))
        val backup = from.backUp()

        val to = device("to")
        to.failure = "write failed: ENOSPC (No space left on device)"
        // After the row of the notebook, during its first page.
        to.failFrom = to.steps + 6
        val error = runCatching { to.restore(backup) }.exceptionOrNull() as IOException
        assertEquals(BackupError.FULL, error.toBackupError())

        to.failFrom = Int.MAX_VALUE
        assertEquals(emptyList<BackupNote>(), to.restore(backup).notes)
        assertEquals(ink, to.app.strokes.load(PAGE))
    }

    @Test
    fun `on a full disk, the assets already here are kept and the others are tried once`() =
        runTest {
            val from = device("from")
            val hashes = List(5) { from.addAsset("photo $it") }
            val images = hashes.mapIndexed { n, hash -> image(n).copy(assetHash = hash) }
            // Its ink is here already: only the assets need room.
            val ink = PageStrokes(listOf(stroke(0)), images = images)
            from.put(NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))))
            val backup = from.backUp()
            val to = device("to")
            to.put(NotebookContent(NOTEBOOK, mapOf(PAGE.id to (PAGE to ink))))
            to.addAsset("photo 4")
            var writes = 0
            to.files.failure = {
                writes++
                0.5
            }

            val report = to.restore(backup)

            assertEquals(BackupError.FULL, report.incomplete)
            assertEquals(
                listOf(BackupNote(BackupNoteKind.MISSING_ASSETS, "Maths", 4)),
                report.notes,
            )
            // One write, and the deletion of what it left.
            assertEquals(2, writes)
            assertTrue(to.assetFile(hashes[4]).isFile)
        }

    @Test
    fun `a cancelled restore stops, and the next one ends it`() = runTest {
        val from = device("from")
        val notebooks = RandomNotebooks(Random(1), listOf(assetOf("a"), assetOf("b"))).notebooks(8)
        from.put(*notebooks.toTypedArray())
        val backup = from.backUp()
        val to = device("to")
        lateinit var restoring: Deferred<Unit>
        restoring = async {
            to.restore(backup) {
                if (it.step == BackupStep.RESTORING_PAGES && it.done == 4L) {
                    restoring.cancel()
                }
            }
        }
        val error = runCatching { restoring.await() }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertTrue(to.content().size in 1..7)
        to.restore(backup)
        assertEquals(notebooks.map { it.notebook.id }.toSet(), to.content().keys)
    }

    @Test
    fun `a file that goes away during the restore stops it`() = runTest {
        val from = device("from")
        from.put(notebook(NOTEBOOK, stroke(0)))
        val backup = from.backUp()
        val to = device("to")
        var openings = 0
        val error =
            runCatching {
                to.app.restorer.restore(
                    { if (openings++ == 0) backup.inputStream() else throw IOException("gone") },
                    null,
                    {},
                    {},
                )
            }
                .exceptionOrNull() as BackupException
        assertEquals(BackupError.FILE_UNREADABLE, error.error)
    }

    // Other versions.

    @Test
    fun `pages of version 1 inside a backup are restored`() = runTest {
        val bytes = checkNotNull(javaClass.getResource("/page-v1/page.pb")).readBytes()
        val expected = readPageFile(bytes, PAGE.id)
        assertNull(expected.readOnly)
        assertTrue(expected.strokes.isNotEmpty())
        val output = ByteArrayOutputStream()
        val writer = BackupWriter(output, HEADER) {}
        writer.writePage(PAGE.id, bytes)
        writer.finish(listOf(SavedNotebook(NOTEBOOK, listOf(SavedPage(PAGE)))))

        val to = device()
        to.restore(output.toByteArray())
        assertEquals(expected, to.app.strokes.load(PAGE))
    }

    private fun checked(backup: ByteArray) = checkBackup({ backup.inputStream() })

    private fun assetsOf(notebooks: List<NotebookContent>) =
        assetRowsOf(notebooks).map { AssetHash(it.hash) }.toSet()

    private fun assetRowsOf(notebooks: List<NotebookContent>): Set<PageAssetEntity> =
        notebooks
            .flatMap { it.pages.values }
            .flatMap { (page, ink) ->
                (ink.images.map { it.assetHash } + listOfNotNull(page.source?.hash)).map {
                    PageAssetEntity(page.id, it.value)
                }
            }
            .toSet()

    private fun NotebookContent.inTrashSince(time: Long) =
        if (notebook.deletedAt == null) this
        else
            copy(
                notebook =
                    notebook.copy(
                        deletedAt = time,
                        updatedAt = maxOf(time, notebook.updatedAt + 1),
                    ),
            )

    private fun assetOf(text: String) = AssetHash(sha256Of(text.toByteArray()))

    private suspend fun TestDevice.inkOf(page: Page) = app.strokes.load(page).strokes

    private fun TestScope.device(name: String = "device") =
        TestDevice(this, File(folder.root, name))
}

internal val HEADER = Header(createdAt = 77, isAutomatic = false, deviceId = PAGE.deviceId)

internal fun notebook(
    notebook: Notebook,
    vararg strokes: Stroke,
): NotebookContent = notebook(notebook, PAGE to strokes.toList())

internal fun notebook(
    notebook: Notebook,
    vararg pages: Pair<Page, List<Stroke>>,
) =
    NotebookContent(
        notebook,
        pages.associate { (page, strokes) -> page.id to (page to PageStrokes(strokes)) },
    )
