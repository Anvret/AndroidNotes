package com.anvret.androidnotes.data.strokes

import com.anvret.androidnotes.data.ReadOnlyReason
import com.anvret.androidnotes.data.StrokeEdit
import java.nio.ByteBuffer
import java.util.zip.CRC32

/** The length and the CRC32 of the protobuf bytes, two big-endian integers. */
private const val HEADER_SIZE = 2 * Int.SIZE_BYTES

/** The content of a journal file: one `length, CRC32, protobuf bytes` record per edit. */
internal class Journal(
    /** The edits up to the first record that cannot be read. */
    val edits: List<StrokeEdit>,
    /** The size of the records of [edits]. What follows in the file is damaged. */
    val validLength: Long,
    /** False when only the last record is incomplete, which is what a crash leaves. */
    val isCorrupted: Boolean,
    /** True when the first record that cannot be read comes from a newer version of the app. */
    val isNewer: Boolean,
)

internal fun encodeRecords(edits: List<StrokeEdit>): ByteArray {
    val payloads = edits.map(::encodeEdit)
    val buffer = ByteBuffer.allocate(payloads.sumOf { HEADER_SIZE + it.size })
    for (payload in payloads) {
        buffer.putInt(payload.size).putInt(crc32(payload, 0, payload.size)).put(payload)
    }
    return buffer.array()
}

internal fun decodeJournal(bytes: ByteArray): Journal {
    val edits = mutableListOf<StrokeEdit>()
    var position = 0
    while (position < bytes.size) {
        val length = validPayloadLength(bytes, position)
        val start = position + HEADER_SIZE
        val edit =
            try {
                length?.let { decodeEdit(bytes.copyOfRange(start, start + it)) }
            } catch (e: PageReadOnlyException) {
                val isNewer = e.reason == ReadOnlyReason.NEWER_VERSION
                return Journal(edits, position.toLong(), isCorrupted = !isNewer, isNewer)
            }
        if (length == null || edit == null) {
            val isCorrupted = !isIncompleteRecord(bytes, position)
            return Journal(edits, position.toLong(), isCorrupted, isNewer = false)
        }
        edits += edit
        position = start + length
    }
    return Journal(edits, position.toLong(), isCorrupted = false, isNewer = false)
}

/** Returns the size of the protobuf bytes of the record at [position], or null if it is damaged. */
private fun validPayloadLength(bytes: ByteArray, position: Int): Int? {
    val available = bytes.size - position - HEADER_SIZE
    if (available <= 0) return null
    val header = ByteBuffer.wrap(bytes, position, HEADER_SIZE)
    val length = header.getInt()
    // No record is empty, but a file system can leave zeros at the end of a file after a crash.
    if (length !in 1..available) return null
    return length.takeIf { crc32(bytes, position + HEADER_SIZE, it) == header.getInt() }
}

/** Tells whether the damaged record at [position] is the last one, cut before its end. */
private fun isIncompleteRecord(bytes: ByteArray, position: Int): Boolean {
    val available = bytes.size - position - HEADER_SIZE
    if (available < 0) return true
    if (ByteBuffer.wrap(bytes, position, HEADER_SIZE).getInt() <= available) return false
    // A damaged length also seems to go past the end. Then intact records can follow.
    return (position + 1 until bytes.size).none { validPayloadLength(bytes, it) != null }
}

internal fun crc32(bytes: ByteArray, offset: Int, length: Int): Int =
    CRC32().apply { update(bytes, offset, length) }.value.toInt()
