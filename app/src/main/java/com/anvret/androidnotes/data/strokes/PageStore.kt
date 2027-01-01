package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import java.io.File
import java.io.IOException
import java.util.UUID

/** A longer journal is merged into the page file (ADR 0002). */
internal const val MAX_JOURNAL_LENGTH = 1024L * 1024

private fun pageFileIn(directory: File, pageId: UUID) = File(directory, "$pageId.pb")

private fun journalFileIn(directory: File, pageId: UUID) = File(directory, "$pageId.journal")

/**
 * A text that changes with the files of a page, without reading them. An append makes the journal
 * longer and a compaction removes it, so this does not rely on the time alone.
 *
 * The journal is looked at first: a compaction replaces the page file, then deletes the journal. In
 * the other order, the old page file without its journal would look like the previous compaction.
 */
internal fun inkVersion(directory: File, pageId: UUID): String =
    listOf(journalFileIn(directory, pageId), pageFileIn(directory, pageId)).joinToString(" ") {
        "${it.lastModified()}:${it.length()}"
    }

/**
 * The files of one page: its page file and its journal (ADR 0002). Every method blocks, and only
 * one may run at a time. There must be one instance per page, because it remembers which part of
 * the journal is safely on disk.
 */
internal class PageStore(
    directory: File,
    private val pageId: UUID,
    private val files: FileLayer,
) {
    private val pageFile = pageFileIn(directory, pageId)
    private val journalFile = journalFileIn(directory, pageId)

    /**
     * The length of the records that are safely on disk, or null when the journal was not read yet.
     * It is not read again after a failed write: what it left may be in the cache but not on disk.
     */
    private var journalLength: Long? = null
    private var isJournalCorrupted = false
    private var maxJournalLength = MAX_JOURNAL_LENGTH

    val isJournalTooLong: Boolean
        get() = (journalLength ?: 0) > maxJournalLength

    /** Reads the page, then applies [pending], the edits that are not on disk yet. */
    fun read(pending: Collection<StrokeEdit>): PageStrokes {
        val content = readFiles()
        pending.forEach { content.merge(it) }
        return PageStrokes(
            content.strokes.values.sortedWith(Stroke.DRAWING_ORDER),
            content.readOnly,
            content.images.values.sortedWith(PageImage.DRAWING_ORDER),
        )
    }

    /**
     * Adds one record per edit to the journal, in one sync. After a failure, the same edits can be
     * appended again.
     *
     * @throws IOException if the edits are not on disk
     */
    fun append(edits: List<StrokeEdit>) {
        val offset = journalLength ?: openJournal()
        keepCorruptedJournal()
        val records = encodeRecords(edits)
        files.append(journalFile, offset, records)
        journalLength = offset + records.size
    }

    /**
     * Merges the journal into the page file. Does nothing if the journal is empty.
     *
     * @throws IOException if it could not finish. The page keeps its content.
     */
    fun compact() {
        if (journalLength == 0L) return
        // If this fails, wait for the journal to grow as much again before the next attempt.
        maxJournalLength = (journalLength ?: 0) + MAX_JOURNAL_LENGTH
        val content = readFiles()
        content.readOnly?.let { throw PageReadOnlyException(it) }
        if (content.journalLength == 0L) return
        // The journal can also have been damaged since it was first read.
        isJournalCorrupted =
            content.isJournalCorrupted || content.journalLength < (journalLength ?: 0)
        keepCorruptedJournal()
        val merged = PageContent(content.strokes.values.toList(), content.images.values.toList())
        writeAtomically(pageFile, encodePageFile(pageId, merged))
        // A crash here is harmless: replaying the journal on the new page file changes nothing.
        files.delete(journalFile)
        journalLength = 0
        maxJournalLength = MAX_JOURNAL_LENGTH
    }

    /**
     * Tells whether the page has a file.
     *
     * @throws IOException if that is not known
     */
    fun hasInk(): Boolean = files.read(journalFile) != null || files.read(pageFile) != null

    /**
     * Writes the page file of a page that has no file yet.
     *
     * @throws IOException if it is not on disk
     */
    fun create(content: PageContent) {
        check(!hasInk()) { "Page $pageId already has ink" }
        writeAtomically(pageFile, encodePageFile(pageId, content))
    }

    private fun openJournal(): Long {
        val content = readFiles()
        content.readOnly?.let { throw PageReadOnlyException(it) }
        return content.journalLength
    }

    private class Content(
        val strokes: MutableMap<UUID, Stroke>,
        val images: MutableMap<UUID, PageImage>,
        val journalLength: Long,
        val isJournalCorrupted: Boolean,
        val readOnly: ReadOnlyReason?,
    ) {
        fun merge(edit: StrokeEdit) {
            strokes.merge(edit)
            images.merge(edit.images)
        }
    }

    private fun readFiles(): Content {
        val strokes = HashMap<UUID, Stroke>()
        val images = HashMap<UUID, PageImage>()
        var readOnly: ReadOnlyReason? = null
        try {
            files.read(pageFile)?.let { bytes ->
                val content = decodePageFile(bytes, pageId)
                content.strokes.forEach { strokes[it.id] = it }
                images.merge(content.images)
            }
        } catch (e: IOException) {
            readOnly = (e as? PageReadOnlyException)?.reason ?: ReadOnlyReason.UNREADABLE
        }
        val journal =
            try {
                decodeJournal(files.read(journalFile) ?: ByteArray(0))
            } catch (_: IOException) {
                return Content(strokes, images, 0, false, readOnly ?: ReadOnlyReason.UNREADABLE)
            }
        if (journal.isNewer && readOnly == null) readOnly = ReadOnlyReason.NEWER_VERSION
        if (readOnly == null && journalLength == null) {
            journalLength = journal.validLength
            isJournalCorrupted = journal.isCorrupted
        }
        return Content(strokes, images, journal.validLength, journal.isCorrupted, readOnly).also {
            content ->
            journal.edits.forEach { content.merge(it) }
        }
    }

    /** Copies a corrupted journal before the caller cuts or deletes it. */
    private fun keepCorruptedJournal() {
        if (!isJournalCorrupted) return
        val bytes = files.read(journalFile) ?: ByteArray(0)
        var copy = File(journalFile.path + ".corrupt")
        var number = 2
        while (true) {
            val existing = files.read(copy)
            if (existing == null) writeAtomically(copy, bytes)
            if (existing == null || existing.contentEquals(bytes)) break
            copy = File("${journalFile.path}.corrupt${number++}")
        }
        isJournalCorrupted = false
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val temporary = File(file.path + ".tmp")
        try {
            files.write(temporary, bytes)
            files.replace(temporary, file)
        } catch (e: IOException) {
            // Gives its room back to a full disk.
            try {
                files.delete(temporary)
            } catch (deleteError: IOException) {
                e.addSuppressed(deleteError)
            }
            throw e
        }
    }
}

/** Merging a state twice changes nothing: the newest one of each image wins (ADR 0005). */
@JvmName("mergeImages")
private fun MutableMap<UUID, PageImage>.merge(images: List<PageImage>) {
    for (image in images) {
        val current = this[image.id]
        if (current == null || image.isNewerThan(current)) this[image.id] = image
    }
}

/** Merging an edit twice changes nothing: the newest version of a stroke wins. */
private fun MutableMap<UUID, Stroke>.merge(edit: StrokeEdit) {
    for (stroke in edit.added) {
        val current = this[stroke.id]
        if (current == null || current.updatedAt < stroke.updatedAt) this[stroke.id] = stroke
    }
    for (change in edit.deletionChanges) {
        val current = this[change.strokeId] ?: continue
        if (current.updatedAt < change.updatedAt) {
            this[change.strokeId] =
                current.copy(deletedAt = change.deletedAt, updatedAt = change.updatedAt)
        }
    }
}
