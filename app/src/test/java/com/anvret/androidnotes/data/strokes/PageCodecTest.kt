package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.proto.ImageMessage
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.data.proto.StrokeMessage
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID
import okio.ByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PageCodecTest {
    @Test
    fun `strokes are unchanged after a round trip`() {
        val points =
            StrokePoints(
                x = intArrayOf(209_999, 0, -1, Int.MAX_VALUE, Int.MIN_VALUE),
                y = intArrayOf(1, 296_999, 296_998, 0, 7),
                t = intArrayOf(0, 4, 8, 13, 100_000),
                pressure = floatArrayOf(0f, 0.1f, 1f / 3, 0.99f, 1f),
                orientation = floatArrayOf(-3.14f, 0f, 1f, 2f, 3.14f),
            )
        val strokes =
            listOf(
                stroke(0, points = points),
                stroke(1, StrokeTool.HIGHLIGHTER).copy(color = 0x80FFEE00.toInt(), deletedAt = 0),
                stroke(2).withDeletedAt(2_000, now = 3_000),
            )

        assertRoundTrip(PageContent(strokes))
    }

    @Test
    fun `opacities are unchanged after a round trip, and may be absent`() {
        val opacities = listOf(null, 0, 1, 127, 255)
        val strokes = opacities.mapIndexed { i, opacity -> stroke(i).copy(opacity = opacity) }

        assertRoundTrip(PageContent(strokes))
    }

    @Test
    fun `images are unchanged after a round trip`() {
        val images =
            listOf(
                image(0),
                image(1)
                    .copy(
                        deletedAt = 0,
                        centerX = Int.MIN_VALUE,
                        centerY = Int.MAX_VALUE,
                        width = 1,
                        height = Int.MAX_VALUE,
                        rotation = -3.14f,
                        crop = ImageCrop(0.1f, 1f / 3, 0.9f, 0.99f),
                        isLocked = true,
                    ),
            )

        assertRoundTrip(PageContent(listOf(stroke(0)), images))
        assertEquals(
            StrokeEdit(images = images),
            decodeEdit(encodeEdit(StrokeEdit(images = images))),
        )
    }

    @Test
    fun `the version 1 sample files are still readable`() {
        // Never regenerate these files: they are what version 1 of the app wrote.
        val pageFile = sample("page.pb")
        val journal = decodeJournal(sample("page.journal"))

        assertEquals(PageContent(SAMPLE_PAGE), decodePageFile(pageFile, PAGE.id))
        assertEquals(SAMPLE_JOURNAL, journal.edits)
        assertEquals(false, journal.isCorrupted)
    }

    @Test
    fun `the version 2 sample files are still readable and written the same way`() {
        // Never regenerate these files either. The code of version 1 found them too new.
        val pageFile = sample("page.pb", version = 2)
        val journal = sample("page.journal", version = 2)

        assertEquals(SAMPLE_PAGE_2, decodePageFile(pageFile, PAGE.id))
        assertEquals(SAMPLE_JOURNAL_2, decodeJournal(journal).edits)
        assertArrayEquals(pageFile, encodePageFile(PAGE.id, SAMPLE_PAGE_2))
        assertArrayEquals(journal, encodeRecords(SAMPLE_JOURNAL_2))
    }

    @Test
    fun `files that are not a valid page are unreadable`() {
        val payload =
            payload(encodePageFile(PAGE.id, PageContent(listOf(stroke(0)), listOf(image(0)))))
        val valid = PageFile.ADAPTER.decode(payload)
        fun withImage(change: ImageMessage.() -> ImageMessage) =
            withFooter(valid.copy(images = valid.images.map(change)).encode())
        fun withStroke(change: StrokeMessage.() -> StrokeMessage) =
            withFooter(valid.copy(strokes = valid.strokes.map(change)).encode())
        val invalid =
            mapOf(
                "empty" to ByteArray(0),
                "only a CRC" to withFooter(ByteArray(0)),
                "no CRC" to payload,
                "not protobuf" to withFooter(ByteArray(50) { 0xFF.toByte() }),
                "cut protobuf" to withFooter(payload.copyOf(payload.size - 3)),
                "other page" to encodePageFile(UUID(1, 1), PageContent(emptyList())),
                "bad id" to withStroke { copy(id = ByteString.of(1, 2)) },
                "bad order key" to withStroke { copy(order_key = "") },
                "unknown tool" to withStroke { copy(tool = StrokeMessage.Tool.TOOL_UNSPECIFIED) },
                "missing y" to withStroke { copy(y = IntArray(0)) },
                "bad opacity" to withStroke { copy(opacity = 256) },
                "bad hash" to withImage { copy(asset_hash = ByteString.of(1, 2)) },
                "no width" to withImage { copy(width = 0) },
                "bad rotation" to withImage { copy(rotation = Float.NaN) },
                "no crop" to withImage { copy(crop_right = 0f) },
                "crop outside" to withImage { copy(crop_bottom = 1.5f) },
            )

        for ((name, bytes) in invalid) assertUnreadable(name, bytes)
    }

    @Test
    fun `any flipped bit makes a page file unreadable`() {
        val valid = sample("page.pb")

        for (bit in 0 until valid.size * Byte.SIZE_BITS) {
            assertUnreadable("bit $bit", flipBit(valid, bit))
        }
    }

    @Test
    fun `a page file cut anywhere is unreadable`() {
        val valid = sample("page.pb")

        for (size in valid.indices) assertUnreadable("$size bytes", valid.copyOf(size))
    }

    @Test
    fun `a newer page file is recognized, unless it is damaged`() {
        val payload = payload(encodePageFile(PAGE.id, PageContent(listOf(stroke(0)))))
        // Field 100, which this version does not know.
        val newer =
            withFooter(
                PageFile.ADAPTER.decode(payload)
                    .copy(schema_version = SCHEMA_VERSION + 1)
                    .encode() + byteArrayOf(0xA0.toByte(), 0x06, 0x01),
            )

        val error =
            assertThrows(PageReadOnlyException::class.java) { decodePageFile(newer, PAGE.id) }
        assertEquals(ReadOnlyReason.NEWER_VERSION, error.reason)
        assertUnreadable("damaged", flipBit(newer, bit = 100))
    }

    @Test
    fun `wrong values never crash the reading of a page file`() {
        val valid = payload(sample("page.pb", version = 2))

        for (position in valid.indices) {
            for (value in Byte.MIN_VALUE..Byte.MAX_VALUE) {
                val damaged = valid.copyOf().also { it[position] = value.toByte() }
                // The CRC matches, as if the app had written these values.
                try {
                    decodePageFile(withFooter(damaged), PAGE.id)
                } catch (_: PageReadOnlyException) {}
            }
        }
    }

    private fun assertRoundTrip(content: PageContent) =
        assertEquals(content, decodePageFile(encodePageFile(PAGE.id, content), PAGE.id))

    private fun assertUnreadable(name: String, bytes: ByteArray) {
        val error =
            assertThrows(name, PageReadOnlyException::class.java) { decodePageFile(bytes, PAGE.id) }
        assertEquals(name, ReadOnlyReason.UNREADABLE, error.reason)
    }

    private fun flipBit(bytes: ByteArray, bit: Int): ByteArray =
        bytes.copyOf().also { it[bit / 8] = (it[bit / 8].toInt() xor (1 shl bit % 8)).toByte() }

    /** The protobuf bytes of a page file, without the CRC32 that follows them. */
    private fun payload(pageFile: ByteArray) = pageFile.copyOf(pageFile.size - 4)

    private fun sample(name: String, version: Int = 1): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/page-v$version/$name")).use { it.readBytes() }

    private companion object {
        val SAMPLE_PAGE =
            listOf(
                stroke(
                    0,
                    points =
                        StrokePoints(
                            x = intArrayOf(10_000, 10_250, 9_900),
                            y = intArrayOf(20_000, 20_001, 25_000),
                            t = intArrayOf(0, 4, 9),
                            pressure = floatArrayOf(0.25f, 0.5f, 0.75f),
                            tilt = floatArrayOf(0f, 0.5f, 1f),
                            orientation = floatArrayOf(-1f, 0f, 1f),
                        ),
                ),
                stroke(1, StrokeTool.HIGHLIGHTER).copy(color = 0x80FFEE00.toInt(), width = 8_000),
                stroke(2).withDeletedAt(2_000, now = 2_000),
            )
        val SAMPLE_JOURNAL =
            listOf(
                StrokeEdit(added = listOf(stroke(3))),
                StrokeEdit(
                    added = listOf(stroke(4)),
                    deletionChanges =
                        listOf(
                            DeletionChange(stroke(3).withDeletedAt(3_000, now = 3_000)),
                            DeletionChange(SAMPLE_PAGE[2].withDeletedAt(null, now = 3_000)),
                        ),
                ),
            )
        val SAMPLE_PAGE_2 =
            PageContent(
                SAMPLE_PAGE + stroke(5, StrokeTool.HIGHLIGHTER).copy(opacity = 100),
                listOf(
                    image(0),
                    image(1)
                        .copy(
                            centerX = -5_000,
                            rotation = 0.5f,
                            crop = ImageCrop(0.25f, 0f, 1f, 0.75f),
                            isLocked = true,
                        ),
                    image(2).copy(deletedAt = 2_000, updatedAt = 2_000),
                ),
            )
        val SAMPLE_JOURNAL_2 =
            SAMPLE_JOURNAL +
                // Strokes and an image moved together.
                StrokeEdit(
                    added = listOf(stroke(6).copy(opacity = 0)),
                    deletionChanges =
                        listOf(DeletionChange(stroke(4).withDeletedAt(4_000, now = 4_000))),
                    images = listOf(image(0).copy(centerX = 1, updatedAt = 4_000)),
                )
    }
}
