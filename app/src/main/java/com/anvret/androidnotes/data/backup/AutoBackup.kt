package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.AutoBackupRepository
import com.anvret.androidnotes.data.AutoBackupResult
import com.anvret.androidnotes.data.AutoBackupRun
import com.anvret.androidnotes.data.AutoBackupState
import com.anvret.androidnotes.data.BackupError
import com.anvret.androidnotes.data.BackupRepository
import com.anvret.androidnotes.data.SavedBackup
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** How many automatic backups of this device stay in the folder (docs/v2.md). */
internal const val KEPT_AUTOMATIC_BACKUPS = 3

/** What a run of [AutoBackup] did. */
internal enum class AutoBackupOutcome {
    /** Turned off in the settings. */
    OFF,
    NO_FOLDER,
    /** One was already made today. */
    ALREADY_TODAY,
    UNCHANGED,
    /** There is no notebook: an empty app must not push the good backups out. */
    NOTHING_TO_SAVE,
    DONE,
    /** Made, but some ink is missing: no older backup is deleted. */
    INCOMPLETE,
    FAILED,
}

/**
 * The automatic backup (ADR 0006): at most once a day, only if something changed, and never without
 * a folder. Once the new backup is checked and complete, the automatic backups of this device
 * beyond the [KEPT_AUTOMATIC_BACKUPS] newest restorable ones are deleted. Backups made by hand, or
 * by another device in the same folder, are never deleted.
 *
 * Plain Kotlin: when it runs is for the caller (WorkManager in the app).
 */
internal class AutoBackup(
    private val backups: BackupRepository,
    private val settings: AutoBackupRepository,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** @throws IOException if the settings cannot be read or saved */
    suspend fun run(): AutoBackupOutcome {
        val state = settings.state.first()
        if (!state.isEnabled) return AutoBackupOutcome.OFF
        if (!backups.hasFolder.first()) return AutoBackupOutcome.NO_FOLDER
        val startedAt = now()
        if (state.hasMadeOneOn(startedAt)) return AutoBackupOutcome.ALREADY_TODAY
        val report =
            try {
                if (!backups.hasChangedSinceLastBackup()) return AutoBackupOutcome.UNCHANGED
                backups.backUp(isAutomatic = true)
            } catch (e: IOException) {
                val error = e.toBackupError()
                if (error == BackupError.NOTHING_TO_SAVE) return AutoBackupOutcome.NOTHING_TO_SAVE
                settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.FAILED, error))
                return AutoBackupOutcome.FAILED
            }
        if (!report.isComplete) {
            settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.INCOMPLETE))
            return AutoBackupOutcome.INCOMPLETE
        }
        deleteOldBackups(report.fileName)
        settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.DONE))
        return AutoBackupOutcome.DONE
    }

    /** On the same day of the calendar, in the time zone of now. */
    private fun AutoBackupState.hasMadeOneOn(time: Long): Boolean {
        val last = lastRun?.takeIf { it.result != AutoBackupResult.FAILED } ?: return false
        return dateOf(last.at) == dateOf(time)
    }

    private fun dateOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone()).toLocalDate()

    /** Whatever fails, nothing more is deleted: the next run tries again. */
    private suspend fun deleteOldBackups(newFileName: String) {
        try {
            val old =
                automaticBackupsToDelete(backups.backups(), newFileName, backups::isRestorable)
            for (backup in old) backups.deleteAutomaticBackup(backup)
        } catch (_: IOException) {
            // The new backup is there all the same.
        }
    }
}

/**
 * The automatic backups of this device to delete once [newFileName] is made and checked: those
 * older than the [kept] newest that [isRestorable], the new one counted first. One that is not
 * restorable does not count, and is left until it is older than these. Backups made by hand or by
 * another device are never returned.
 *
 * Empty if the new backup is not in [backups]. Everything is checked before anything is returned:
 * if [isRestorable] fails, so does this, and nothing is deleted.
 *
 * @param backups the backups of the folder, in any order
 */
internal suspend fun automaticBackupsToDelete(
    backups: List<SavedBackup>,
    newFileName: String,
    isRestorable: suspend (SavedBackup) -> Boolean,
    kept: Int = KEPT_AUTOMATIC_BACKUPS,
): List<SavedBackup> {
    val ours = backups.filter { it.isAutomatic && it.isFromThisDevice }
    val new = ours.find { it.fileName == newFileName } ?: return emptyList()
    var count = 1
    val toDelete = mutableListOf<SavedBackup>()
    for (backup in (ours - new).sortedByDescending { it.createdAt }) {
        if (count >= kept) toDelete += backup else if (isRestorable(backup)) count++
    }
    return toDelete
}

/** What the background work must do, whenever the setting or the folder changes. */
internal interface AutoBackupScheduler {
    /** Keeps it if it is scheduled already. */
    fun schedule()

    fun cancel()
}

/**
 * Schedules the automatic backup while it is on and has a folder, and cancels it otherwise. Never
 * returns.
 */
internal suspend fun followAutoBackup(
    settings: Flow<AutoBackupState>,
    hasFolder: Flow<Boolean>,
    scheduler: AutoBackupScheduler,
) {
    combine(settings, hasFolder) { state, folder -> state.isEnabled && folder }
        .distinctUntilChanged()
        .collect { isOn -> if (isOn) scheduler.schedule() else scheduler.cancel() }
}
