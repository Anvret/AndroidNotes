package com.anvret.androidnotes.data.thumbnails

import com.anvret.androidnotes.model.PageTheme
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32

/** Each theme has its own file, so that going from one to the other draws nothing again. */
internal fun thumbnailFile(directory: File, pageId: UUID, theme: PageTheme): File =
    when (theme) {
        PageTheme.LIGHT -> File(directory, "$pageId.webp")
        PageTheme.DARK -> File(directory, "$pageId-dark.webp")
    }

/** The length of the source and the CRC32 of all that precedes it, two big-endian integers. */
private const val FOOTER_SIZE = 2 * Int.SIZE_BYTES

/**
 * The content of a thumbnail file: the WebP image, then [source], the text saying what it was drawn
 * from. Image viewers ignore what follows the image. Both are in one file so that they always
 * match.
 */
internal fun encodeThumbnail(picture: ByteArray, source: String): ByteArray {
    val sourceBytes = source.encodeToByteArray()
    val buffer = ByteBuffer.allocate(picture.size + sourceBytes.size + FOOTER_SIZE)
    buffer.put(picture).put(sourceBytes).putInt(sourceBytes.size)
    buffer.putInt(crc32(buffer.array(), buffer.position()))
    return buffer.array()
}

/** Returns the image, or null if [bytes] is damaged or was not drawn from [source]. */
internal fun decodeThumbnail(bytes: ByteArray, source: String): ByteArray? {
    if (bytes.size < FOOTER_SIZE) return null
    val footer = ByteBuffer.wrap(bytes, bytes.size - FOOTER_SIZE, FOOTER_SIZE)
    val sourceSize = footer.getInt()
    if (footer.getInt() != crc32(bytes, bytes.size - Int.SIZE_BYTES)) return null
    val pictureSize = bytes.size - FOOTER_SIZE - sourceSize
    if (sourceSize < 0 || pictureSize < 0) return null
    if (bytes.decodeToString(pictureSize, pictureSize + sourceSize) != source) return null
    return bytes.copyOf(pictureSize)
}

private fun crc32(bytes: ByteArray, length: Int): Int =
    CRC32().apply { update(bytes, 0, length) }.value.toInt()
