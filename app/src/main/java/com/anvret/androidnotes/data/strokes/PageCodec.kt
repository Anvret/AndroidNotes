package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.DeletionChange
import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import com.anvret.androidnotes.data.proto.DeletionChangeMessage
import com.anvret.androidnotes.data.proto.ImageMessage
import com.anvret.androidnotes.data.proto.JournalRecord
import com.anvret.androidnotes.data.proto.PageFile
import com.anvret.androidnotes.data.proto.StrokeMessage
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.ImageCrop
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString

/**
 * The version of the page file and of the journal records (page.proto). Version 2 added the images
 * and the opacity of a stroke (ADR 0005). Version 1 is read as it is, and its page is written as
 * version 2 at its next compaction.
 */
internal const val SCHEMA_VERSION = 2

private const val UUID_SIZE = 16
private const val HASH_SIZE = 32

/**
 * The CRC32 of the protobuf bytes, a big-endian integer after them. It must stay the same in every
 * later version of the format: a newer page is recognized only once its CRC32 matches.
 */
private const val FOOTER_SIZE = Int.SIZE_BYTES

/** The page cannot be read completely, so it must not be written. */
internal class PageReadOnlyException(val reason: ReadOnlyReason, cause: Throwable? = null) :
    IOException("Read-only page: $reason", cause)

/** What a page file holds. */
internal data class PageContent(
    val strokes: List<Stroke>,
    val images: List<PageImage> = emptyList(),
)

internal fun encodePageFile(pageId: UUID, content: PageContent): ByteArray =
    withFooter(
        PageFile(
                schema_version = SCHEMA_VERSION,
                page_id = pageId.toBytes(),
                strokes = content.strokes.map { it.toMessage() },
                images = content.images.map { it.toMessage() },
            )
            .encode(),
    )

/** @throws PageReadOnlyException if [bytes] is not a page file of [pageId] this app can read */
internal fun decodePageFile(bytes: ByteArray, pageId: UUID): PageContent = decode {
    val file = PageFile.ADAPTER.decode(withoutFooter(bytes))
    checkVersion(file.schema_version)
    require(file.page_id.toUuid() == pageId) { "The file belongs to another page" }
    PageContent(file.strokes.map { it.toStroke() }, file.images.map { it.toImage() })
}

/** The content of a page file that is not one of this device, or why it cannot be read. */
internal fun readPageFile(bytes: ByteArray, pageId: UUID): PageStrokes =
    try {
        val content = decodePageFile(bytes, pageId)
        // An old file can have them in the order they were written.
        PageStrokes(
            content.strokes.sortedWith(Stroke.DRAWING_ORDER),
            images = content.images.sortedWith(PageImage.DRAWING_ORDER),
        )
    } catch (e: PageReadOnlyException) {
        PageStrokes(emptyList(), e.reason)
    }

/** Returns the content of a page file: [payload], the protobuf bytes, then their CRC32. */
internal fun withFooter(payload: ByteArray): ByteArray =
    ByteBuffer.allocate(payload.size + FOOTER_SIZE)
        .put(payload)
        .putInt(crc32(payload, 0, payload.size))
        .array()

/** Returns the protobuf bytes of a page file, once their CRC32 is checked. */
private fun withoutFooter(bytes: ByteArray): ByteArray {
    val size = bytes.size - FOOTER_SIZE
    require(size >= 0) { "No CRC32" }
    require(ByteBuffer.wrap(bytes).getInt(size) == crc32(bytes, 0, size)) { "Wrong CRC32" }
    return bytes.copyOf(size)
}

internal fun encodeEdit(edit: StrokeEdit): ByteArray =
    JournalRecord(
            schema_version = SCHEMA_VERSION,
            added = edit.added.map { it.toMessage() },
            deletion_changes =
                edit.deletionChanges.map {
                    DeletionChangeMessage(
                        stroke_id = it.strokeId.toBytes(),
                        updated_at = it.updatedAt,
                        deleted_at = it.deletedAt,
                    )
                },
            images = edit.images.map { it.toMessage() },
        )
        .encode()

/** @throws PageReadOnlyException if [bytes] is not an edit this app can read */
internal fun decodeEdit(bytes: ByteArray): StrokeEdit = decode {
    val record = JournalRecord.ADAPTER.decode(bytes)
    checkVersion(record.schema_version)
    StrokeEdit(
        added = record.added.map { it.toStroke() },
        deletionChanges =
            record.deletion_changes.map {
                DeletionChange(it.stroke_id.toUuid(), it.deleted_at, it.updated_at)
            },
        images = record.images.map { it.toImage() },
    )
}

private inline fun <T> decode(block: () -> T): T =
    try {
        block()
    } catch (e: PageReadOnlyException) {
        throw e
    } catch (e: IOException) {
        throw PageReadOnlyException(ReadOnlyReason.UNREADABLE, e)
    } catch (e: RuntimeException) {
        // Damaged bytes can hold any value: a bad one must not crash the app.
        throw PageReadOnlyException(ReadOnlyReason.UNREADABLE, e)
    }

private fun checkVersion(version: Int) {
    if (version > SCHEMA_VERSION) throw PageReadOnlyException(ReadOnlyReason.NEWER_VERSION)
    require(version > 0) { "No schema version" }
}

private fun Stroke.toMessage() =
    StrokeMessage(
        id = id.toBytes(),
        device_id = deviceId.toBytes(),
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = deletedAt,
        order_key = orderKey.value,
        tool =
            when (tool) {
                StrokeTool.PEN -> StrokeMessage.Tool.PEN
                StrokeTool.HIGHLIGHTER -> StrokeMessage.Tool.HIGHLIGHTER
            },
        brush_version = brushVersion,
        color = color,
        width = width,
        x = deltas(points.size, points::x),
        y = deltas(points.size, points::y),
        t = deltas(points.size, points::t),
        pressure = floats(points.hasPressure, points.size, points::pressure),
        tilt = floats(points.hasTilt, points.size, points::tilt),
        orientation = floats(points.hasOrientation, points.size, points::orientation),
        opacity = opacity,
    )

private fun StrokeMessage.toStroke() =
    Stroke(
        id = id.toUuid(),
        deviceId = device_id.toUuid(),
        createdAt = created_at,
        updatedAt = updated_at,
        deletedAt = deleted_at,
        orderKey = FractionalIndex(order_key),
        tool =
            when (tool) {
                StrokeMessage.Tool.PEN -> StrokeTool.PEN
                StrokeMessage.Tool.HIGHLIGHTER -> StrokeTool.HIGHLIGHTER
                StrokeMessage.Tool.TOOL_UNSPECIFIED -> throw IllegalArgumentException("No tool")
            },
        brushVersion = brush_version,
        color = color,
        width = width,
        points =
            StrokePoints(
                x = sums(x),
                y = sums(y),
                t = sums(t),
                pressure = pressure.takeIf { it.isNotEmpty() },
                tilt = tilt.takeIf { it.isNotEmpty() },
                orientation = orientation.takeIf { it.isNotEmpty() },
            ),
        opacity = opacity,
    )

private fun PageImage.toMessage() =
    ImageMessage(
        id = id.toBytes(),
        device_id = deviceId.toBytes(),
        created_at = createdAt,
        updated_at = updatedAt,
        deleted_at = deletedAt,
        order_key = orderKey.value,
        asset_hash = assetHash.value.decodeHex(),
        center_x = centerX,
        center_y = centerY,
        width = width,
        height = height,
        rotation = rotation,
        crop_left = crop.left,
        crop_top = crop.top,
        crop_right = crop.right,
        crop_bottom = crop.bottom,
        locked = isLocked,
    )

private fun ImageMessage.toImage(): PageImage {
    require(asset_hash.size == HASH_SIZE) { "Not a SHA-256" }
    return PageImage(
        id = id.toUuid(),
        deviceId = device_id.toUuid(),
        createdAt = created_at,
        updatedAt = updated_at,
        deletedAt = deleted_at,
        orderKey = FractionalIndex(order_key),
        assetHash = AssetHash(asset_hash.hex()),
        centerX = center_x,
        centerY = center_y,
        width = width,
        height = height,
        rotation = rotation,
        crop = ImageCrop(crop_left, crop_top, crop_right, crop_bottom),
        isLocked = locked,
    )
}

private inline fun deltas(size: Int, value: (Int) -> Int): IntArray {
    var previous = 0
    return IntArray(size) { index ->
        val current = value(index)
        (current - previous).also { previous = current }
    }
}

private fun sums(deltas: IntArray): IntArray {
    var sum = 0
    return IntArray(deltas.size) { index ->
        sum += deltas[index]
        sum
    }
}

private inline fun floats(present: Boolean, size: Int, value: (Int) -> Float): FloatArray =
    if (present) FloatArray(size) { value(it) } else FloatArray(0)

internal fun UUID.toBytes(): ByteString =
    ByteBuffer.allocate(UUID_SIZE)
        .putLong(mostSignificantBits)
        .putLong(leastSignificantBits)
        .array()
        .toByteString()

internal fun ByteString.toUuid(): UUID {
    require(size == UUID_SIZE) { "Not a UUID" }
    val buffer = asByteBuffer()
    return UUID(buffer.getLong(), buffer.getLong())
}
