package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageImage
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

internal val DEVICE_ID: UUID = UUID.fromString("d0000000-0000-4000-8000-000000000001")

internal val PAGE =
    Page(
        id = UUID.fromString("a0000000-0000-4000-8000-000000000001"),
        notebookId = UUID.fromString("b0000000-0000-4000-8000-000000000001"),
        orderKey = FractionalIndex("a0"),
        format = PageFormat.A4,
        orientation = PageOrientation.PORTRAIT,
        background = PageBackground.BLANK,
        createdAt = 1_000,
        updatedAt = 1_000,
        deletedAt = null,
        deviceId = DEVICE_ID,
    )

/** The [number]th stroke of a page, from 0 to 61. */
internal fun stroke(
    number: Int,
    tool: StrokeTool = StrokeTool.PEN,
    points: StrokePoints = StrokePoints(intArrayOf(number), intArrayOf(2), intArrayOf(0)),
) =
    Stroke(
        id = UUID(0x4000, number.toLong()),
        deviceId = DEVICE_ID,
        createdAt = 1_000,
        updatedAt = 1_000,
        deletedAt = null,
        orderKey =
            generateSequence(FractionalIndex("a0")) { FractionalIndex.between(it, null) }
                .elementAt(number),
        tool = tool,
        brushVersion = 1,
        color = 0xFF000000.toInt(),
        width = 500,
        points = points,
    )

/** The [number]th image of a page, from 0 to 61. */
internal fun image(number: Int) =
    PageImage(
        id = UUID(0x5000, number.toLong()),
        deviceId = DEVICE_ID,
        createdAt = 1_000,
        updatedAt = 1_000,
        deletedAt = null,
        orderKey = stroke(number).orderKey,
        assetHash = assetHash(number),
        centerX = 100_000,
        centerY = 150_000,
        width = 80_000,
        height = 60_000,
    )

internal fun assetHash(number: Int) = AssetHash("%064x".format(number + 1))

/**
 * A disk on which operations can fail. [failure] receives the number of the operation that writes
 * (from 0) and returns the part of its bytes to write before failing, or null when it works.
 */
internal class FailingFileLayer(var failure: (operation: Int) -> Double? = { null }) : FileLayer {
    var operations = 0
        private set

    /** Files that the disk does not give back. */
    var unreadable: Set<File> = emptySet()

    override fun read(file: File): ByteArray? {
        if (file in unreadable) throw IOException("I/O error")
        return DiskFileLayer.read(file)
    }

    override fun write(file: File, bytes: ByteArray) =
        attempt(bytes) { DiskFileLayer.write(file, it) }

    override fun write(file: File, content: InputStream) =
        attempt(content.readBytes()) { DiskFileLayer.write(file, it) }

    override fun append(file: File, offset: Long, bytes: ByteArray) =
        attempt(bytes) { DiskFileLayer.append(file, offset, it) }

    override fun replace(source: File, target: File) =
        attempt(null) { DiskFileLayer.replace(source, target) }

    override fun delete(file: File) = attempt(null) { DiskFileLayer.delete(file) }

    override fun list(directory: File) = DiskFileLayer.list(directory)

    private fun attempt(bytes: ByteArray?, operation: (ByteArray) -> Unit) {
        val writtenPart = failure(operations++)
        if (writtenPart == null) return operation(bytes ?: ByteArray(0))
        if (bytes != null) operation(bytes.copyOf((bytes.size * writtenPart).toInt()))
        throw IOException("No space left on device")
    }
}
