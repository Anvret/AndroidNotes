package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupNote
import com.anvret.androidnotes.data.BackupNoteKind
import com.anvret.androidnotes.data.PageAssetEntity
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.merge.NOTEBOOK
import com.anvret.androidnotes.data.strokes.PAGE
import com.anvret.androidnotes.data.strokes.image
import com.anvret.androidnotes.data.strokes.readPageFile
import com.anvret.androidnotes.data.strokes.stroke
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.PageSource
import com.anvret.androidnotes.model.PageSourceKind
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Restores the backup kept in the test resources: see its README. */
class BackupSampleTest {
    @get:Rule val folder = TemporaryFolder()

    private val picture = AssetHash(sha256Of("a picture".toByteArray()))
    private val oldPage = resource("/page-v1/page.pb")

    private val old = PAGE to readPageFile(oldPage, PAGE.id)
    private val new =
        PAGE.copy(id = UUID(8, 1), orderKey = FractionalIndex("a1")) to
            PageStrokes(
                listOf(stroke(0), stroke(1).withDeletedAt(5_000, now = 5_000)),
                images = listOf(image(0).copy(assetHash = picture)),
            )
    private val deleted =
        PAGE.copy(
            id = UUID(8, 2),
            orderKey = FractionalIndex("a2"),
            updatedAt = 6_000,
            deletedAt = 6_000,
        ) to PageStrokes(listOf(stroke(2)))
    private val damaged = PAGE.copy(id = UUID(8, 3), orderKey = FractionalIndex("a3"))
    private val trashed =
        NOTEBOOK.copy(id = UUID(8, 4), title = "Physique", updatedAt = 7_000, deletedAt = 7_000)
    private val imported =
        PAGE.copy(
            id = UUID(8, 5),
            notebookId = trashed.id,
            source = PageSource(picture, PageSourceKind.PDF, 2),
        ) to PageStrokes(listOf(stroke(3)))

    @Test
    fun `the sample is restored entirely`() = runTest {
        val sample = resource("/backup-v1/sample.zip")
        val device = TestDevice(this, folder.root)

        val report = device.restore(sample)

        assertEquals(listOf(BackupNote(BackupNoteKind.DAMAGED_IN_BACKUP, "Maths")), report.notes)
        val content = device.content()
        assertEquals(setOf(NOTEBOOK.id, trashed.id), content.keys)
        val live = content.getValue(NOTEBOOK.id)
        assertEquals(NOTEBOOK, live.notebook)
        assertEquals(old, live.pages[PAGE.id])
        assertEquals(new, live.pages[new.first.id])
        assertEquals(deleted, live.pages[deleted.first.id])
        val unreadable = live.pages.getValue(damaged.id)
        assertEquals(damaged, unreadable.first)
        assertEquals(ReadOnlyReason.UNREADABLE, unreadable.second.readOnly)
        assertArrayEquals(byteArrayOf(1, 2, 3), device.pageFile(damaged).readBytes())
        val inTrash = content.getValue(trashed.id)
        assertEquals(trashed.copy(updatedAt = device.now, deletedAt = device.now), inTrash.notebook)
        assertEquals(mapOf(imported.first.id to imported), inTrash.pages)
        assertTrue(device.assetFile(picture).isFile)
        // The damaged page keeps it for the day it is repaired.
        assertTrue(PageAssetEntity(damaged.id, picture.value) in device.dao.assets)
        assertEquals(77_000L, readHeader { sample.inputStream() }.createdAt)
    }

    private fun resource(name: String): ByteArray =
        checkNotNull(javaClass.getResource(name)) { name }.readBytes()
}
