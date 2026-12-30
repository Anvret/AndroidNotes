package com.anvret.androidnotes.export

import com.anvret.androidnotes.data.NotebookRepository
import com.anvret.androidnotes.data.SettingsRepository
import com.anvret.androidnotes.data.StrokeRepository
import com.anvret.androidnotes.export.ExportException.Reason
import com.anvret.androidnotes.model.AppSettings
import com.anvret.androidnotes.model.PdfStrokeStyle
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** The app that receives a file may read it long after the share: a mail waiting for a network. */
private val KEPT_FOR = 1.days

/**
 * Makes PDFs in [directory], each in its own folder, so that two exports of a notebook never
 * overwrite each other and the file keeps a readable name. Android can empty it at any time.
 */
internal class PdfNotebookExporter(
    private val directory: File,
    private val notebookRepository: NotebookRepository,
    private val strokeRepository: StrokeRepository,
    private val settingsRepository: SettingsRepository,
    private val names: ExportNames,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val openFile: (File) -> OutputStream = File::outputStream,
    private val newDocument: (PdfStrokeStyle) -> ExportDocument,
) : NotebookExporter {
    override fun export(notebookId: UUID, pageId: UUID?): Flow<ExportStep> = flow {
        deleteOldFiles()
        val notebook =
            notebookRepository.notebooks.first().find { it.id == notebookId }
                ?: throw ExportException(Reason.MISSING)
        val pages =
            notebookRepository.pages(notebookId).first().withIndex().filter {
                pageId == null || it.value.id == pageId
            }
        if (pages.isEmpty()) throw ExportException(Reason.MISSING)
        val pageNumber = if (pageId == null) null else pages.single().index + 1

        val file =
            newDocument(strokeStyle()).use { document ->
                emit(ExportStep.Drawing(0, pages.size))
                // One page at a time: only its drawing stays in memory, not its strokes.
                pages.forEachIndexed { done, (index, page) ->
                    val content = strokeRepository.load(page)
                    if (content.readOnly != null) {
                        throw ExportException(Reason.PAGE_READ_ONLY, index + 1)
                    }
                    document.addPage(page, content.strokes)
                    emit(ExportStep.Drawing(done + 1, pages.size))
                }
                emit(ExportStep.Writing)
                write(document, names.fileName(notebook.title, pageNumber))
            }
        emit(ExportStep.Done(file))
    }
        .flowOn(dispatcher)

    /**
     * Read once per export, so that a PDF never mixes both styles. Settings that cannot be read do
     * not prevent the export.
     */
    private suspend fun strokeStyle(): PdfStrokeStyle =
        try {
            settingsRepository.settings.first().pdfStrokeStyle
        } catch (_: IOException) {
            AppSettings().pdfStrokeStyle
        }

    /** Leaves nothing on the disk if it fails or is cancelled. */
    private suspend fun write(document: ExportDocument, name: String): File {
        val context = currentCoroutineContext()
        val folder = File(directory, UUID.randomUUID().toString())
        try {
            Files.createDirectories(folder.toPath())
            val file = File(folder, name)
            openFile(file).use { stream ->
                val output = FailureKeepingStream(stream) { context.isActive }
                document.writeTo(output)
                output.failure?.let { throw it }
            }
            context.ensureActive()
            return file
        } catch (e: Throwable) {
            folder.deleteRecursively()
            throw e
        }
    }

    /** The recent files stay: another app may still be reading them. */
    private fun deleteOldFiles() {
        val limit = now() - KEPT_FOR.inWholeMilliseconds
        directory.listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
    }
}

/**
 * Keeps the first [failure] instead of throwing it, then drops what follows: Android's PDF code
 * catches the exceptions of the stream it writes to, so a full disk would give a truncated file
 * without a word. Also drops everything once [isWanted] is false.
 */
private class FailureKeepingStream(
    private val output: OutputStream,
    private val isWanted: () -> Boolean,
) : OutputStream() {
    var failure: IOException? = null
        private set

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (failure != null || !isWanted()) return
        try {
            output.write(bytes, offset, length)
        } catch (e: IOException) {
            failure = e
        }
    }
}
