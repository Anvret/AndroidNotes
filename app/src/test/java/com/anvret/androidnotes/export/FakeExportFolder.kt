package com.anvret.androidnotes.export

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Keeps the files in memory, by URI. */
class FakeExportFolder : ExportFolder {
    /** The content of the published files. */
    val published = mutableMapOf<String, String>()

    /** The names asked for, those of the files never published included. */
    val names = mutableMapOf<String, String>()

    /** The files neither published nor deleted. */
    var pendingCount = 0
        private set

    var wrapOutput: (OutputStream) -> OutputStream = { it }
    var publishFailure: IOException? = null
    var deleteFailure: IOException? = null

    override fun create(name: String): PendingFile {
        val uri = "content://downloads/${names.size}"
        names[uri] = name
        pendingCount++
        val content = ByteArrayOutputStream()
        return object : PendingFile {
            override fun openOutput() = wrapOutput(content)

            override fun publish(): String {
                publishFailure?.let { throw it }
                pendingCount--
                published[uri] = content.toString()
                return uri
            }

            override fun delete() {
                deleteFailure?.let { throw it }
                pendingCount--
            }
        }
    }
}
