package com.anvret.androidnotes.data.images

import com.anvret.androidnotes.data.FakeAssetRepository
import com.anvret.androidnotes.data.ImageImportException
import com.anvret.androidnotes.data.ImageImportException.Reason
import com.anvret.androidnotes.data.ImportedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val JPEG_START = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1)
private val PROGRESSIVE = JPEG_START.copyOf(3) + byteArrayOf(0xC2.toByte(), 0, 2)
private val PNG_START = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

class FileImageImporterTest {
    @get:Rule val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, "import") }
    private val assets = FakeAssetRepository()
    private var open: (String) -> InputStream? = { ByteArrayInputStream(JPEG_START) }

    private val codec =
        object : ImageCodec {
            var info: ImageInfo? = ImageInfo(1_000, 500, UPRIGHT)
            var isComplete = true
            var reduce: (File) -> Boolean = { target ->
                target.writeBytes(ByteArray(7))
                true
            }
            var reducedTypes = mutableListOf<ImageType>()

            override fun info(file: File) = info

            override fun isComplete(file: File) = isComplete

            override fun reduce(
                file: File,
                type: ImageType,
                reduction: ImageReduction,
                target: File,
                onBand: () -> Unit,
            ): Boolean {
                reducedTypes += type
                onBand()
                return reduce(target)
            }
        }

    private val importer by lazy {
        FileImageImporter(directory, assets, { open(it) }, codec, maxFileBytes = 100)
    }

    @Test
    fun `a small image is stored as it is, held until its page has it`() {
        val image = import { image ->
            assertEquals(1, assets.held)
            assertEquals(listOf(image.hash), assets.stored)
            image
        }
        assertEquals(1_000, image.widthPx)
        assertEquals(500, image.heightPx)
        assertTrue("the same bytes", image.hash.value.startsWith("ffd8ff01"))
        assertTrue(codec.reducedTypes.isEmpty())
        assertNothingLeft()
    }

    @Test
    fun `the reduced file is the one that is stored, in the type of the original`() {
        codec.info = ImageInfo(8_000, 6_000, 6)
        open = { ByteArrayInputStream(PNG_START) }
        val image = import { it }
        assertEquals(3_000, image.widthPx)
        assertEquals(4_000, image.heightPx)
        assertTrue(image.hash.value.endsWith("%08x".format(7)))
        assertEquals(listOf(ImageType.PNG), codec.reducedTypes)
        assertNothingLeft()
    }

    @Test
    fun `a photo of 200 million pixels is accepted, and a small progressive one is rewritten`() {
        codec.info = ImageInfo(16_320, 12_240, UPRIGHT)
        assertEquals(4_000, import { it }.widthPx)
        codec.reducedTypes.clear()
        codec.info = ImageInfo(1_000, 500, UPRIGHT)
        open = { ByteArrayInputStream(PROGRESSIVE) }
        assertEquals(1_000, import { it }.widthPx)
        assertEquals(listOf(ImageType.JPEG), codec.reducedTypes)
    }

    @Test
    fun `each failure says why and leaves nothing`() {
        assertFailure(Reason.UNREADABLE) { open = { null } }
        assertFailure(Reason.UNREADABLE) { open = { throw IOException("offline") } }
        assertFailure(Reason.UNREADABLE) { open = { throw SecurityException("not yours") } }
        assertFailure(Reason.UNREADABLE) { open = { ByteArrayInputStream(ByteArray(0)) } }
        assertFailure(Reason.UNREADABLE) { open = { BrokenStream() } }
        assertFailure(Reason.TOO_LARGE) { open = { ByteArrayInputStream(ByteArray(101)) } }
        assertFailure(Reason.UNSUPPORTED) { open = { "GIF89a".byteInputStream() } }
        assertFailure(Reason.UNSUPPORTED) { open = { ByteArrayInputStream(ByteArray(2)) } }
        open = { ByteArrayInputStream(JPEG_START) }
        assertFailure(Reason.DAMAGED) { codec.info = null }
        assertFailure(Reason.TOO_LARGE) { codec.info = ImageInfo(20_000, 20_000, UPRIGHT) }
        open = { ByteArrayInputStream(PROGRESSIVE) }
        assertFailure(Reason.TOO_LARGE) { codec.info = ImageInfo(8_000, 6_000, UPRIGHT) }
        open = { ByteArrayInputStream(JPEG_START) }
        assertFailure(Reason.DAMAGED) { codec.isComplete = false }
        codec.isComplete = true
        assertFailure(Reason.DAMAGED) { codec.reduce = { false } }
        assertFailure(Reason.TOO_LARGE) { codec.reduce = { throw OutOfMemoryError() } }
    }

    @Test
    fun `a full disk is not the fault of the image`() {
        assets.failure = IOException("full")
        assertStorageFailure()
        assets.failure = null
        codec.info = ImageInfo(8_000, 6_000, UPRIGHT)
        codec.reduce = { throw IOException("full") }
        assertStorageFailure()
    }

    @Test
    fun `what an interrupted import left is deleted by the next one`() {
        directory.mkdirs()
        File(directory, "old").writeText("left by a killed app")
        import { assertFalse(File(directory, "old").exists()) }
        assertNothingLeft()
    }

    /** A cloud file that does not come. */
    @Test
    fun `a cancellation does not wait for the source`() {
        val isReading = CompletableDeferred<Unit>()
        val isClosed = CountDownLatch(1)
        open = {
            object : InputStream() {
                override fun read(): Int {
                    isReading.complete(Unit)
                    isClosed.await(20, TimeUnit.SECONDS)
                    throw IOException("closed")
                }

                override fun close() = isClosed.countDown()
            }
        }
        runBlocking {
            val importing = launch(Dispatchers.Default) { importer.import("uri") {} }
            isReading.await()
            withTimeout(10_000) { importing.cancelAndJoin() }
        }
        assertEquals("the read was woken up", 0L, isClosed.count)
        assertTrue(assets.stored.isEmpty())
    }

    @Test
    fun `an open that is stuck does not hold a cancellation either`() {
        val isOpening = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        open = {
            isOpening.complete(Unit)
            release.await(20, TimeUnit.SECONDS)
            ByteArrayInputStream(JPEG_START)
        }
        runBlocking {
            val importing = launch(Dispatchers.Default) { importer.import("uri") {} }
            isOpening.await()
            withTimeout(10_000) { importing.cancelAndJoin() }
        }
        release.countDown()
        assertTrue(assets.stored.isEmpty())
    }

    private fun <T> import(use: suspend (ImportedImage) -> T): T = runBlocking {
        importer.import("uri", use)
    }

    private fun assertFailure(reason: Reason, prepare: () -> Unit) {
        prepare()
        val failure =
            assertThrows(ImageImportException::class.java) { import { error("Not reached") } }
        assertEquals(reason, failure.reason)
        assertTrue(assets.stored.isEmpty())
        assertNothingLeft()
    }

    private fun assertStorageFailure() {
        val failure = assertThrows(IOException::class.java) { import { error("Not reached") } }
        assertNull(failure as? ImageImportException)
        assertNothingLeft()
    }

    private fun assertNothingLeft() =
        assertEquals(emptyList<File>(), directory.listFiles().orEmpty().toList())

    /** A download that stops in the middle. */
    private class BrokenStream : InputStream() {
        private var left = 3

        override fun read(): Int = if (left-- > 0) 0xFF else throw IOException("offline")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            b[off] = read().toByte()
            return 1
        }
    }
}
