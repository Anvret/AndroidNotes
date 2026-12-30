package com.anvret.androidnotes.export

import java.io.IOException
import java.io.OutputStream

const val PDF_MIME_TYPE = "application/pdf"

/** Where the exported files go, out of the app. Its functions fail with an [IOException]. */
interface ExportFolder {
    /**
     * Starts a file that nobody sees until it is published. A file that already has this [name] is
     * kept: the new one gets a number.
     */
    fun create(name: String): PendingFile
}

/** A file being written: it ends with [publish] or [delete]. */
interface PendingFile {
    fun openOutput(): OutputStream

    /** Shows the complete file, and returns the content URI that other apps can read. */
    fun publish(): String

    fun delete()
}
