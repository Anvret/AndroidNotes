package com.anvret.androidnotes.data.images

import java.io.DataInputStream
import java.io.EOFException
import java.io.File

private const val PNG_INTERLACE_OFFSET = 28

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

/**
 * Whether the whole image comes several times, more and more precise: progressive JPEG, interlaced
 * PNG. A decoder then needs all of it in memory, even for a small part. False if the header is
 * damaged: the decoders say so later.
 */
internal fun isProgressive(file: File, type: ImageType): Boolean =
    try {
        DataInputStream(file.inputStream().buffered()).use {
            when (type) {
                ImageType.JPEG -> it.isProgressiveJpeg()
                ImageType.PNG -> {
                    it.skipFully(PNG_INTERLACE_OFFSET)
                    it.readUnsignedByte() != 0
                }
            }
        }
    } catch (_: EOFException) {
        false
    }

/** Looks for the segment that describes the image: its marker says how it is coded. */
private fun DataInputStream.isProgressiveJpeg(): Boolean {
    skipFully(2)
    while (true) {
        if (readUnsignedByte() != 0xFF) return false
        var marker = readUnsignedByte()
        while (marker == 0xFF) marker = readUnsignedByte()
        when (marker) {
            0xC2,
            0xC6,
            0xCA,
            0xCE -> return true
            // Huffman and arithmetic tables, which look like the description.
            0xC4,
            0xC8,
            0xCC -> {}
            in 0xC0..0xCF,
            // The pixels.
            0xDA -> return false
        }
        val length = readUnsignedShort()
        if (length < 2) return false
        skipFully(length - 2)
    }
}

private fun DataInputStream.skipFully(count: Int) {
    var left = count
    while (left > 0) {
        val skipped = skipBytes(left)
        if (skipped == 0) throw EOFException()
        left -= skipped
    }
}
