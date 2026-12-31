package com.anvret.androidnotes.data.images

import com.anvret.androidnotes.data.AssetRepository
import com.anvret.androidnotes.data.ImageImportException
import com.anvret.androidnotes.data.ImageImportException.Reason
import com.anvret.androidnotes.data.ImageImporter
import com.anvret.androidnotes.data.ImportedImage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private const val MAX_FILE_BYTES = 100L * 1024 * 1024

/** Above this, decoding could take minutes. The largest phone photos have 200 million. */
private const val MAX_PIXELS = 250_000_000L

private const val BUFFER_BYTES = 64 * 1024

/** The types that are imported, with the first bytes of their files. */
internal enum class ImageType(private vararg val signature: Int) {
    JPEG(0xFF, 0xD8, 0xFF),
    PNG(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);

    private fun matches(start: ByteArray) =
        start.size >= signature.size &&
            signature.indices.all { start[it] == signature[it].toByte() }

    companion object {
        private const val LONGEST = 8

        /** Whatever its name says. Null if it is something else. */
        fun of(file: File): ImageType? {
            val start = ByteArray(LONGEST)
            val count = file.inputStream().use { it.read(start) }
            return entries.find { it.matches(start.copyOf(maxOf(0, count))) }
        }
    }
}

/** Opens what the picker of Android gave. */
internal fun interface ImageSource {
    /**
     * May block for long, and fail in any way: it is the code of another app. Null if it gives
     * nothing.
     */
    fun open(uri: String): InputStream?
}

/** Decodes and writes the images, apart so that the importer is tested without Android. */
internal interface ImageCodec {
    /** Null if the header cannot be read. */
    fun info(file: File): ImageInfo?

    /** Whether the whole file can be decoded. */
    fun isComplete(file: File): Boolean

    /**
     * Writes the reduced image in [target], in the same [type]. Calls [onBand] before each band,
     * which can throw to give up. Returns false if the original cannot be decoded, and fails with
     * an [IOException] if the storage does.
     */
    fun reduce(
        file: File,
        type: ImageType,
        reduction: ImageReduction,
        target: File,
        onBand: () -> Unit,
    ): Boolean
}

/**
 * Works on a copy in [directory], in the cache: the source can only be read once, and may be slow.
 * What an interrupted import leaves there is deleted by the next one. One instance for the app.
 */
internal class FileImageImporter(
    private val directory: File,
    private val assets: AssetRepository,
    private val source: ImageSource,
    private val codec: ImageCodec,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ImageImporter {
    /** For the copies: a cancelled import does not wait for a source that is stuck. */
    private val copies = CoroutineScope(SupervisorJob() + dispatcher)

    /** Those of the running imports. */
    private val temporaryFiles = ConcurrentHashMap.newKeySet<File>()

    override suspend fun <T> import(uri: String, use: suspend (ImportedImage) -> T): T =
        withContext(dispatcher) {
            deleteLeftovers()
            val original = newFile()
            val reduced = newFile()
            try {
                copyFrom(uri, original)
                val image = prepare(original, reduced)
                assets.import(open = { image.file.inputStream() }) { hash ->
                    use(ImportedImage(hash, image.width, image.height))
                }
            } finally {
                delete(original)
                delete(reduced)
            }
        }

    private class Prepared(val file: File, val width: Int, val height: Int)

    /** Checks the image, and reduces it in [reduced] if needed. */
    private suspend fun prepare(original: File, reduced: File): Prepared {
        val type = ImageType.of(original) ?: throw ImageImportException(Reason.UNSUPPORTED)
        val info = codec.info(original) ?: throw ImageImportException(Reason.DAMAGED)
        if (info.width.toLong() * info.height > MAX_PIXELS) {
            throw ImageImportException(Reason.TOO_LARGE)
        }
        val context = currentCoroutineContext()
        context.ensureActive()
        try {
            if (!codec.isComplete(original)) throw ImageImportException(Reason.DAMAGED)
            context.ensureActive()
            val reduction = ImageReduction(info)
            if (!reduction.isNeeded) return Prepared(original, info.width, info.height)
            if (!codec.reduce(original, type, reduction, reduced) { context.ensureActive() }) {
                throw ImageImportException(Reason.DAMAGED)
            }
            return Prepared(reduced, reduction.uprightWidth, reduction.uprightHeight)
        } catch (e: OutOfMemoryError) {
            throw ImageImportException(Reason.TOO_LARGE, e)
        }
    }

    private suspend fun copyFrom(uri: String, target: File) {
        val opened = AtomicReference<InputStream?>()
        val copy = copies.async {
            try {
                val input = open(uri)
                opened.set(input)
                input.use { copy(it, target, isActive = { isActive }) }
            } finally {
                // Cancelled while it was stuck: the import is over and has deleted its files.
                if (!isActive) target.delete()
            }
        }
        try {
            copy.await()
        } finally {
            if (!copy.isCompleted) {
                copy.cancel()
                // Often the only way to wake up a read.
                closeQuietly(opened.get())
            }
        }
    }

    private fun open(uri: String): InputStream =
        try {
            source.open(uri)
        } catch (e: IOException) {
            throw ImageImportException(Reason.UNREADABLE, e)
        } catch (e: RuntimeException) {
            // For example a SecurityException, or whatever the other app throws.
            throw ImageImportException(Reason.UNREADABLE, e)
        } ?: throw ImageImportException(Reason.UNREADABLE)

    private fun copy(input: InputStream, target: File, isActive: () -> Boolean) {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        target.outputStream().use { output ->
            while (isActive()) {
                val count =
                    try {
                        input.read(buffer)
                    } catch (e: IOException) {
                        throw ImageImportException(Reason.UNREADABLE, e)
                    }
                if (count < 0) break
                total += count
                if (total > maxFileBytes) throw ImageImportException(Reason.TOO_LARGE)
                output.write(buffer, 0, count)
            }
        }
        if (total == 0L) throw ImageImportException(Reason.UNREADABLE)
    }

    private fun closeQuietly(input: InputStream?) {
        try {
            input?.close()
        } catch (_: IOException) {}
    }

    private fun newFile(): File {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot create $directory")
        }
        return File(directory, UUID.randomUUID().toString()).also { temporaryFiles += it }
    }

    private fun delete(file: File) {
        file.delete()
        temporaryFiles -= file
    }

    private fun deleteLeftovers() {
        for (file in directory.listFiles().orEmpty()) if (file !in temporaryFiles) file.delete()
    }
}
