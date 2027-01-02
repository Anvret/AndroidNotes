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

/** The results of a run that made a backup. */
private val MADE = setOf(AutoBackupResult.DONE, AutoBackupResult.INCOMPLETE)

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
 * a folder. Once the new backup is checked, the old ones are deleted as [automaticBackupsToDelete]
 * says. Backups made by hand, by another device or install, or copied by the user, are never
 * deleted.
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
                if (!backups.hasChangedSinceLastBackup(evenIfIncomplete = true)) {
                    return AutoBackupOutcome.UNCHANGED
                }
                // Stays if the run is stopped or the app killed: the settings tell it did not end.
                settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.STARTED))
                backups.backUp(isAutomatic = true)
            } catch (e: IOException) {
                val error = e.toBackupError()
                if (error == BackupError.NOTHING_TO_SAVE) {
                    settings.saveLastRun(state.lastRun)
                    return AutoBackupOutcome.NOTHING_TO_SAVE
                }
                settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.FAILED, error))
                return AutoBackupOutcome.FAILED
            }
        settings.addOwnBackup(report.fileName, report.isComplete)
        deleteOldBackups(report.fileName)
        return if (report.isComplete) {
            settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.DONE))
            AutoBackupOutcome.DONE
        } else {
            settings.saveLastRun(AutoBackupRun(startedAt, AutoBackupResult.INCOMPLETE))
            AutoBackupOutcome.INCOMPLETE
        }
    }

    /** On the same day of the calendar, in the time zone of now. */
    private fun AutoBackupState.hasMadeOneOn(time: Long): Boolean {
        val last = lastRun?.takeIf { it.result in MADE } ?: return false
        return dateOf(last.at) == dateOf(time)
    }

    private fun dateOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone()).toLocalDate()

    /** Whatever fails, nothing more is deleted: the next run tries again. */
    private suspend fun deleteOldBackups(newFileName: String) {
        try {
            val own = settings.state.first().ownBackups
            var found = emptySet<String>()
            // Under the lock of the backups and restores: a restore never loses its file.
            val deleted = backups.deleteAutomaticBackups { list ->
                found = list.mapTo(HashSet()) { it.fileName }
                automaticBackupsToDelete(list, own, newFileName, now(), backups::isRestorable)
            }
            // Those that are gone, whoever deleted them, are forgotten.
            settings.keepOwnBackups(found - deleted)
        } catch (_: IOException) {
            // The new backup is there all the same.
        }
    }
}

/**
 * The automatic backups to delete once [newFileName] is made and checked. Only those that this
 * install made ([own], by exact name), with an automatic header of this device and a date that is
 * not after [now] (a clock once ahead must not hold the places for ever), are looked at.
 *
 * The new one comes first, the others the newest first. The [kept] newest complete ones that are
 * restorable (read entirely) stay; an incomplete one stays only if it is the newest one and no
 * complete one is newer. One that is not restorable does not count, and stays until [kept] complete
 * ones are newer. An incomplete backup never makes a complete one go: after an incomplete new one,
 * only older incomplete ones are deleted.
 *
 * Empty if the new backup is not in [backups] or in [own]. Everything is checked before anything is
 * returned: if [isRestorable] fails, so does this, and nothing is deleted.
 *
 * @param backups the backups of the folder, in any order
 * @param own by file name, whether it is complete
 */
internal suspend fun automaticBackupsToDelete(
    backups: List<SavedBackup>,
    own: Map<String, Boolean>,
    newFileName: String,
    now: Long,
    isRestorable: suspend (SavedBackup) -> Boolean,
    kept: Int = KEPT_AUTOMATIC_BACKUPS,
): List<SavedBackup> {
    val ours = backups.filter { it.isAutomatic && it.isFromThisDevice && it.fileName in own }
    val new = ours.find { it.fileName == newFileName } ?: return emptyList()
    val isNewComplete = own.getValue(newFileName)
    val others = (ours - new).filter { it.createdAt <= now }.sortedByDescending { it.createdAt }
    var completeCount = 0
    var hasIncomplete = false
    val toDelete = mutableListOf<SavedBackup>()
    for (backup in listOf(new) + others) {
        val isComplete = own.getValue(backup.fileName)
        suspend fun counts() = backup == new || isRestorable(backup)
        when {
            completeCount >= kept -> toDelete += backup
            isComplete -> if (counts()) completeCount++
            // Not needed: a newer one holds the same ink or more.
            completeCount > 0 || hasIncomplete -> toDelete += backup
            counts() -> hasIncomplete = true
        }
    }
    return if (isNewComplete) toDelete else toDelete.filter { !own.getValue(it.fileName) }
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
