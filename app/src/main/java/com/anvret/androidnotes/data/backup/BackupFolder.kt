package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The files that Android's pickers give access to. Everything blocks, and fails with an
 * [IOException]: [BackupError.FOLDER_MISSING] when the folder itself cannot be used.
 */
internal interface BackupStorage {
    /** Keeps the access to a folder after a restart. */
    fun keepFolder(uri: String)

    fun releaseFolder(uri: String)

    /** @throws BackupException if there is no such folder, or no access to it any more */
    fun folder(uri: String): BackupFolder

    /** Keeps the access to a file after a restart, if Android accepts. */
    fun keepFile(uri: String)

    fun releaseFile(uri: String)

    fun file(uri: String): BackupDocument
}

internal interface BackupFolder {
    /** For the user. */
    val name: String

    /** Its files, without the folders. */
    fun list(): List<BackupDocument>

    /**
     * Creates an empty file. The app that keeps the folder can change the name, for example with a
     * number if it is taken, or with another extension: see [BackupDocument.name].
     */
    fun create(name: String): BackupDocument
}

internal interface BackupDocument {
    val uri: String

    val name: String

    /** Null if it is not known. */
    fun size(): Long?

    fun openInput(): InputStream

    /** Everything is written, and as far as Android allows it on the disk, once it is closed. */
    fun openOutput(): OutputStream

    /**
     * Gives it another name, maybe not exactly [name]. This document must not be used after that.
     *
     * @return null if the app that keeps the folder cannot do it: then nothing changed
     */
    fun rename(name: String): BackupDocument?

    fun delete()
}

/** Whether a disk is full, whatever the layer that says so. */
internal fun Throwable.isDiskFull(): Boolean =
    generateSequence(this) { it.cause }
        .take(10)
        .any { error ->
            val message = error.message.orEmpty()
            FULL_DISK_MESSAGES.any { it in message }
        }

/** Of the system calls (Android then the JVM), and of SQLite. */
private val FULL_DISK_MESSAGES = listOf("ENOSPC", "No space left", "EDQUOT", "disk is full")

internal fun IOException.toBackupError(): BackupError =
    when {
        this is BackupException && error != BackupError.STORAGE -> error
        isDiskFull() -> BackupError.FULL
        else -> BackupError.STORAGE
    }
