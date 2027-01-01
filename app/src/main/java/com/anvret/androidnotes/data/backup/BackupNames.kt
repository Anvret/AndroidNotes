package com.anvret.androidnotes.data.backup

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** At the end of the name of a backup that is being written or checked. */
private const val TEMPORARY_SUFFIX = ".tmp"

/** The user can still have one of another device, or of a backup that is running. */
private const val HOURS_BEFORE_CLEANUP = 24L

/** The same in every language, and without a character that a file system refuses. */
private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")

/** A folder that has the name already can add a number before the last extension. */
private val TEMPORARY_NAME =
    Regex(
        """AndroidNotes (?:auto )?(\d{4}-\d\d-\d\d \d\d\.\d\d\.\d\d)\.zip(?: \(\d+\))?\.tmp.*""",
    )

/**
 * The names of the files of a folder of backups. They are only for the user: what a file is, its
 * [Header] says.
 */
internal object BackupNames {
    fun backup(createdAt: Long, isAutomatic: Boolean, zone: ZoneId = ZoneId.systemDefault()) =
        "AndroidNotes ${if (isAutomatic) "auto " else ""}" +
            "${DATE.format(Instant.ofEpochMilli(createdAt).atZone(zone))}.zip"

    fun temporary(name: String) = name + TEMPORARY_SUFFIX

    /** Whatever an app added at the end of the name. */
    fun isTemporary(name: String) = TEMPORARY_NAME.matches(name)

    /** Whether a file was left by a backup that never ended, long ago. */
    fun isAbandoned(name: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val date = TEMPORARY_NAME.matchEntire(name)?.groupValues?.get(1) ?: return false
        val startedAt =
            try {
                LocalDateTime.parse(date, DATE)
            } catch (_: DateTimeParseException) {
                return false
            }
        val time = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        return ChronoUnit.HOURS.between(startedAt, time) >= HOURS_BEFORE_CLEANUP
    }

    /** The first of `name.zip`, `name (2).zip`... that is not in [taken]. */
    fun free(name: String, taken: Set<String>): String =
        generateSequence(1) { it + 1 }
            .map { if (it == 1) name else "${name.removeSuffix(".zip")} ($it).zip" }
            .first { candidate -> taken.none { it.equals(candidate, ignoreCase = true) } }
}
